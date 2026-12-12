package campusloop.jobs;

// 审计报表的具体工厂，通过统一创建协议接入任务队列和发布模板。
public final class AuditTaskCreator extends TaskCreator {
  @Override
  public ReportKind kind() {
    return ReportKind.AUDIT;
  }

  @Override
  public ExportTask create(JobService service, ExportJob job) {
    return new AuditExportTask(service, job);
  }
}
