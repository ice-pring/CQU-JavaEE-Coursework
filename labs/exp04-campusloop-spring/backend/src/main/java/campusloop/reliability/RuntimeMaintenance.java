package campusloop.reliability;

import campusloop.authorization.AccessControl;
import campusloop.authorization.AccessSubject;
import campusloop.authorization.AccessTarget;
import campusloop.authorization.AuditStore;
import campusloop.authorization.Permission;
import campusloop.persistence.ConversationRepository;
import campusloop.persistence.Database;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongConsumer;

// 单个有界维护循环由Spring管理，停止应用时先结束工作再释放数据库。
public final class RuntimeMaintenance implements AutoCloseable {
  public record Pulse(LocalDateTime time, int expired, int delivered, int failures, String error) {}

  private final Database database;
  private final Clock clock;
  private final NotificationEvents notifications;
  private final OrderExpiry expiry;
  private final ConversationRepository conversations;
  private final LongConsumer onOrderExpired;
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
  private LocalDateTime nextDraftCleanup = LocalDateTime.MIN;

  public RuntimeMaintenance(Database database, Clock clock, NotificationEvents notifications,
      ConversationRepository conversations, LongConsumer onOrderExpired) {
    this.database = database;
    this.clock = clock;
    this.notifications = notifications;
    this.conversations = conversations;
    this.onOrderExpired = onOrderExpired;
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

  // 维护轮次使用同一个周期锁，防止定时任务与人工触发重复运行。
  public Pulse tick() {
    if (!cycle.tryLock()) return latest;
    try {
      var expired = expiry.expireDue(32);
      // 先尝试生成收件箱通知，再提示订单参与人拉取超时结果。
      var messages = notifications.dispatchDue(32);
      expired.closedOrders().forEach(onOrderExpired::accept);
      var now = LocalDateTime.now(clock);
      // 读取接口校验时限，维护循环定期清除数据库中的过期原文。
      if (!now.isBefore(nextDraftCleanup)) {
        conversations.clearExpiredDrafts();
        nextDraftCleanup = now.plusSeconds(15);
      }
      latest =
          new Pulse(
              now,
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
