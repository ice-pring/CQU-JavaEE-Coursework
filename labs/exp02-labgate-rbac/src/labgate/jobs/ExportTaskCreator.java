package labgate.jobs;

public final class ExportTaskCreator extends TaskCreator {
  public String kind() {
    return "EXPORT_LOANS";
  }

  public String permission() {
    return "report:export";
  }

  protected BackgroundTask createTask(TaskContext c, String input) {
    return new ExportLoansTask(c);
  }
}
