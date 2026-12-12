package campusloop.jobs;

import campusloop.persistence.TransactionFailure;
import java.nio.file.Files;
import java.security.DigestOutputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HexFormat;

// 固定任务骨架；具体报表仅负责在授权快照中提取行和表头。
public abstract class ExportTask implements Runnable {
  protected final JobService service;
  protected final ExportJob job;

  protected ExportTask(JobService service, ExportJob job) {
    this.service = service;
    this.job = job;
  }

  // 子类负责在给定连接和授权范围内提取报表，外层模板统一控制事务、资源与发布。
  protected abstract ExportDataset select(Connection c) throws SQLException;

  // 模板方法固定读取、写入、准备凭据和发布步骤，各报表共享同一异常收尾规则。
  @Override
  public final void run() {
    try {
      ExportDataset data = service.snapshot(job, this::select);
      bounded(data.rows().size());
      service.rowsReady(job, data.rows().size(), data.sourceTime());
      var digest = ExportFiles.digest();
      int count;
      // 先写本次任务的临时文件，摘要按实际写入的字节计算。
      try (var output = new DigestOutputStream(service.files().open(job.token()), digest)) {
        var writer = new CountingReportWriter(service.writer().create(output));
        try (writer) {
          writer.header(data.headings());
          for (int index = 0; index < data.rows().size(); index++) {
            // 分段报告进度，同时重新检查任务是否取消、授权范围是否变化。
            if (index % 128 == 0) service.progress(job, index);
            writer.row(data.rows().get(index));
          }
        }
        count = writer.rows();
      }
      service.progress(job, count);
      var proof =
          new PreparedExport(
              count,
              Files.size(service.files().part(job.token())),
              HexFormat.of().formatHex(digest.digest()));
      // 先提交文件凭据，再改名发布；中断后仍有凭据可核验。
      service.prepare(job, proof);
      service.files().publish(job.token());
      service.publish(job);
    } catch (JobStopped stopped) {
      service.stop(job, stopped.status(), stopped.getMessage());
    } catch (TransactionFailure failure) {
      if (failure.outcome() == TransactionFailure.Outcome.UNKNOWN) service.uncertain(job);
      else service.stop(job, JobStatus.FAILED, "导出遇到数据访问问题，请重新创建任务。");
    } catch (Exception failure) {
      Exception reason =
          failure instanceof java.io.UncheckedIOException wrapped ? wrapped.getCause() : failure;
      System.getLogger(getClass().getName())
          .log(System.Logger.Level.WARNING, "导出任务 #" + job.id() + "生成失败", failure);
      service.stop(
          job,
          reason instanceof ArtifactInvalid ? JobStatus.CORRUPT : JobStatus.FAILED,
          reason instanceof ArtifactInvalid
                  || reason instanceof campusloop.application.BusinessException
              ? reason.getMessage()
              : "生成文件时遇到读写问题，请重新创建任务。");
    }
  }

  protected static void bounded(long rows) {
    if (rows > JobService.MAX_ROWS)
      throw new campusloop.application.BusinessException(422, "本次记录超过20000行，请缩小筛选范围后重新导出。");
  }
}
