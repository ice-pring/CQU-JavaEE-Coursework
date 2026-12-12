package labgate.jobs;

/** 工厂方法模式：创建器构造具体任务，运行框架使用统一的任务抽象。 */
public abstract class TaskCreator {
  public abstract String kind();

  public abstract String permission();

  public final BackgroundTask build(TaskContext context, String input) {
    return createTask(context, input);
  }

  protected abstract BackgroundTask createTask(TaskContext context, String input);
}
