package campusloop.jobs;

// 调度器依赖创建器协议，具体报表决定所创建的任务类型。
public abstract class TaskCreator {
  public abstract ReportKind kind();

  public abstract ExportTask create(JobService service, ExportJob job);
}
