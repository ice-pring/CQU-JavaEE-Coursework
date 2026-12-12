package labgate.jobs;

import java.util.concurrent.atomic.AtomicBoolean;

/** 进程安全退出的协作信号；用户取消意图另在 JDBC 事务中持久化。 */
public final class CancellationToken {
  private final AtomicBoolean cancelled = new AtomicBoolean();

  public void request() {
    cancelled.set(true);
  }

  public boolean requested() {
    return cancelled.get();
  }
}
