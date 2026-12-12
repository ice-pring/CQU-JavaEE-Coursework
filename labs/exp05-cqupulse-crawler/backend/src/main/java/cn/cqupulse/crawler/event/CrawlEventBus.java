package cn.cqupulse.crawler.event;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 采集领域事件发布总线（GoF 观察者模式 — Subject）。
 * 使用 {@link CopyOnWriteArrayList} 适配“启动期注册、运行期高频同步广播”场景；
 * 单观察者异常将被捕获隔离并计入原子失败指标与告警日志，保障主流程不中断且下游故障可观测。
 */
public final class CrawlEventBus {
  private static final Logger LOG = LoggerFactory.getLogger(CrawlEventBus.class);

  private final List<CrawlEventListener> listeners = new CopyOnWriteArrayList<>();
  private final AtomicLong totalFailures = new AtomicLong();
  private final Map<String, AtomicLong> failureByListener = new ConcurrentHashMap<>();

  public CrawlEventBus(List<CrawlEventListener> initialListeners) {
    if (initialListeners != null) {
      this.listeners.addAll(initialListeners);
    }
  }

  /** 运行期动态追加观察者（如测试桩或扩展监听器）。 */
  public void register(CrawlEventListener listener) {
    listeners.add(listener);
  }

  /** 同步向所有观察者依次广播事件，捕获隔离单点异常并累加失败计数。 */
  public void publish(CrawlEvent event) {
    for (CrawlEventListener listener : listeners) {
      try {
        listener.onEvent(event);
      } catch (Exception ex) {
        String name = listener.getClass().getSimpleName();
        if (name.isBlank()) name = listener.getClass().getName();
        totalFailures.incrementAndGet();
        failureByListener.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
        LOG.warn("CrawlEvent 观察者 {} 处理阶段 [{}] 失败（已隔离并计入告警）: {}",
            name, event == null ? "UNKNOWN" : event.stage(), ex.getMessage());
      }
    }
  }

  /** 返回所有观察者累计异常总数，供健康检查与监控告警使用。 */
  public long totalListenerFailures() {
    return totalFailures.get();
  }

  /** 按监听器类名顺序导出分项失败计数快照。 */
  public Map<String, Long> listenerFailureCounts() {
    Map<String, Long> snapshot = new LinkedHashMap<>();
    failureByListener.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(e -> snapshot.put(e.getKey(), e.getValue().get()));
    return snapshot;
  }

  /** 返回已注册观察者类名列表，供系统架构面板展示。 */
  public List<String> listenerNames() {
    return listeners.stream().map(l -> l.getClass().getSimpleName()).toList();
  }
}
