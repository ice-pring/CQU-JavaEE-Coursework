package campusloop.api;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class PresenceRegistry {
  private static final long ACTIVE_WINDOW = Duration.ofSeconds(35).toMillis();
  // 保留关闭标签页的短期顺序信息，避免较旧心跳使标签恢复在线。
  private static final long RETRY_WINDOW = Duration.ofMinutes(2).toMillis();
  private static final long HISTORY_WINDOW = Duration.ofDays(30).toMillis();
  private final Clock clock;
  private final Map<Tab, Activity> tabs = new HashMap<>();
  private final Map<Long, Long> last = new HashMap<>();
  private long lastCleanup = Long.MIN_VALUE;

  PresenceRegistry(Clock clock) { this.clock = clock; }

  private record Tab(String session, String id) {}
  private record Activity(long account, long time, long sequence, boolean active) {}
  record Status(boolean online, Long minutesAgo) {}

  synchronized void pulse(String session, String id, long account, long sequence, boolean active) {
    long now = clock.millis();
    var tab = new Tab(session, id);
    var previous = tabs.get(tab);
    // 关闭通知可能比正在传输的心跳先到，较旧的心跳不得重新点亮该标签页。
    if (previous != null && previous.sequence() >= sequence) return;
    tabs.put(tab, new Activity(account, now, sequence, active));
    last.merge(account, now, Math::max);
    if (lastCleanup == Long.MIN_VALUE || now - lastCleanup >= ACTIVE_WINDOW) {
      tabs.values().removeIf(activity -> now - activity.time() >= RETRY_WINDOW);
      last.values().removeIf(time -> now - time >= HISTORY_WINDOW);
      lastCleanup = now;
    }
  }

  synchronized void leave(String session) {
    tabs.keySet().removeIf(tab -> tab.session().equals(session));
  }

  synchronized long total() {
    long now = clock.millis();
    // 同一个账号在多个标签页或设备上活动时，在线人数仍只计一次。
    return tabs.values().stream().filter(activity -> current(activity, now))
        .map(Activity::account).distinct().count();
  }

  synchronized Status status(long account) {
    long now = clock.millis();
    boolean online = tabs.values().stream()
        .anyMatch(activity -> activity.account() == account && current(activity, now));
    Long seen = last.get(account);
    Long minutes = seen == null || now - seen >= HISTORY_WINDOW ? null
        : Math.max(0, now - seen) / Duration.ofMinutes(1).toMillis();
    return new Status(online, minutes);
  }

  // 只有仍处于活动状态且最近收到心跳的标签计入在线。
  private boolean current(Activity activity, long now) {
    return activity.active() && now - activity.time() < ACTIVE_WINDOW;
  }
}
