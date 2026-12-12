package campusloop.reliability;

import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.AuditStore;
import campusloop.authorization.Permission;
import campusloop.persistence.Database;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

// 单个有界维护循环由ServletContext拥有，停止容器时先结束工作再释放数据库。
public final class RuntimeMaintenance implements AutoCloseable {
  public record Pulse(LocalDateTime time, int expired, int delivered, int failures, String error) {}

  private final Database database;
  private final Clock clock;
  private final NotificationEvents notifications;
  private final OrderExpiry expiry;
  private final AtomicBoolean started = new AtomicBoolean();
  private final ReentrantLock cycle = new ReentrantLock();
  private final ScheduledExecutorService executor =
      Executors.newSingleThreadScheduledExecutor(
          task -> {
            Thread thread = new Thread(task, "campusloop-maintenance");
            thread.setDaemon(true);
            return thread;
          });
  private volatile Pulse latest;

  public RuntimeMaintenance(Database database, Clock clock, NotificationEvents notifications) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
    expiry = new OrderExpiry(database, clock, notifications);
  }

  public void start() {
    if (started.compareAndSet(false, true))
      executor.scheduleWithFixedDelay(this::tick, 1, 2, TimeUnit.SECONDS);
  }

  public boolean isRunning() {
    return started.get() && !executor.isShutdown();
  }

  public Pulse latest() {
    return latest;
  }

  public Pulse tick() {
    if (!cycle.tryLock()) return latest;
    try {
      var expired = expiry.expireDue(32);
      var messages = notifications.dispatchDue(32);
      latest =
          new Pulse(
              LocalDateTime.now(clock),
              expired.closed(),
              messages.delivered(),
              expired.failed() + messages.failed(),
              "");
    } catch (RuntimeException error) {
      latest =
          new Pulse(
              LocalDateTime.now(clock),
              0,
              0,
              1,
              error.getMessage() == null ? "维护暂未完成" : error.getMessage());
      System.getLogger(getClass().getName())
          .log(System.Logger.Level.WARNING, "运行维护将在下一周期重试", error);
    } finally {
      cycle.unlock();
    }
    return latest;
  }

  public Pulse runNow(AccessSubject subject) {
    database.transaction(
        c -> {
          var decision =
              AccessControl.require(c, subject, Permission.SYSTEM_OPERATE, AccessTarget.system());
          AuditStore.write(
              c,
              subject,
              "system:maintain",
              AccessTarget.system(),
              "SUCCESS",
              decision.revision(),
              "已受理一次运行维护",
              "处理到期预订及通知积压；处理结果见运行中心。",
              clock);
          return null;
        });
    return tick();
  }

  @Override
  public void close() {
    executor.shutdown();
    try {
      if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
        executor.shutdownNow();
        if (!executor.awaitTermination(5, TimeUnit.SECONDS))
          System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING, "维护线程结束超时");
      }
    } catch (InterruptedException interrupted) {
      executor.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }
}
