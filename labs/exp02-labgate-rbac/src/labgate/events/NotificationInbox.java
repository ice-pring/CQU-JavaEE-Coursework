package labgate.events;

import java.util.*;
import java.util.concurrent.*;

/** 工作线程只投递通知；前台在安全的菜单边界读取，避免破坏输入行。 */
public final class NotificationInbox implements EventObserver {
  private final ConcurrentMap<String, ConcurrentLinkedQueue<String>> messages =
      new ConcurrentHashMap<>();

  public void onEvent(AppEvent e) {
    var queue = messages.computeIfAbsent(e.ownerId(), k -> new ConcurrentLinkedQueue<>());
    if (queue.size() < 100) queue.add(e.message());
  }

  public List<String> drain(String user) {
    var q = messages.get(user);
    if (q == null) return List.of();
    List<String> out = new ArrayList<>();
    String m;
    while ((m = q.poll()) != null) out.add(m);
    return List.copyOf(out);
  }
}
