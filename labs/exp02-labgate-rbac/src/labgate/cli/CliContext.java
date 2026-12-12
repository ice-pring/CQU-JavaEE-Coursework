package labgate.cli;

import labgate.App;
import labgate.domain.Session;

/** 只存在于前台线程；后台任务收到独立的不可变 Session。 */
public final class CliContext {
  public final App app;
  public final ConsoleView view;
  public final boolean demo;
  public Session session;

  public CliContext(App app, ConsoleView view, boolean demo) {
    this.app = app;
    this.view = view;
    this.demo = demo;
  }
}
