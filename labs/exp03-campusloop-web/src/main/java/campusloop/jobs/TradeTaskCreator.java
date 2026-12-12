package campusloop.jobs;

// 交易报表的具体工厂，把任务构造细节与通用调度流程分开。
public final class TradeTaskCreator extends TaskCreator {
  @Override
  public ReportKind kind() {
    return ReportKind.TRADES;
  }

  @Override
  public ExportTask create(JobService service, ExportJob job) {
    return new TradeExportTask(service, job);
  }
}
