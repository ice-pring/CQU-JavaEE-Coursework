package cn.cqupulse.crawler.fetch;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 按主机维度隔离的三态熔断保护装饰器（GoF 装饰器模式 — 第 5 层最外层入口，包裹 {@link RetryableFetcher}）。
 * 状态流转：{@code CLOSED} 连续网络/5xx 故障达阈值跳闸 {@code OPEN}（冷却期内 0ms 返回 503，跳过下层重试与限流）；
 * 冷却到期后惰性切换 {@code HALF_OPEN} 放行探测——非服务端故障（2xx/304/4xx）即恢复 {@code CLOSED}，再次故障则立刻重开 {@code OPEN}。
 */
public final class CircuitBreakerFetcher implements HttpFetcher {
  /** 主机熔断器三态：闭合放行、熔断打开、冷却到期半开探测 */
  public enum CircuitState { CLOSED, OPEN, HALF_OPEN }

  /** 主机熔断只读快照（{@code OPEN} 冷却已过但尚未收到探测请求时，{@code state} 主动计算为 {@code HALF_OPEN}）。 */
  public record HostCircuitSnapshot(
      String host,
      String state,
      int consecutiveFailures,
      int totalTrips,
      long remainingCooldownMs) {}

  /** 单主机可变状态机容器，所有读写均通过 {@code synchronized (breaker)} 保护 */
  private static final class HostBreaker {
    CircuitState state = CircuitState.CLOSED;
    int consecutiveFailures = 0;
    int totalTrips = 0;
    long openUntilMs = 0L;
  }

  private final HttpFetcher delegate;
  private final int failureThreshold;
  private final long cooldownMs;
  /** 可注入时钟源（生产为系统时钟），便于单测推进冷却期而无需真实等待 */
  private final LongSupplier clockMs;
  /** 按小写主机名分片的熔断器表，确保单站故障与其余健康站点完全隔离 */
  private final Map<String, HostBreaker> breakers = new ConcurrentHashMap<>();

  public CircuitBreakerFetcher(HttpFetcher delegate, int failureThreshold, long cooldownMs) {
    this(delegate, failureThreshold, cooldownMs, System::currentTimeMillis);
  }

  /** 支持自定义时钟源的全参构造（{@code failureThreshold >= 2}，{@code cooldownMs >= 1000}）。 */
  public CircuitBreakerFetcher(HttpFetcher delegate, int failureThreshold, long cooldownMs, LongSupplier clockMs) {
    this.delegate = delegate;
    this.failureThreshold = Math.max(2, failureThreshold);
    this.cooldownMs = Math.max(1000L, cooldownMs);
    this.clockMs = clockMs;
  }

  /** 带主机熔断守卫的抓取入口：仅在状态检查与收敛阶段短暂持锁，网络 I/O 全程无锁执行。 */
  @Override
  public FetchResult fetch(FetchRequest request) {
    String host = extractHost(request.url());
    HostBreaker breaker = breakers.computeIfAbsent(host, k -> new HostBreaker());
    long now = clockMs.getAsLong();

    // 1. 前置门控：OPEN 冷却期内直接快速失败，到期则惰性转入 HALF_OPEN 放行探测
    synchronized (breaker) {
      if (breaker.state == CircuitState.OPEN) {
        if (now < breaker.openUntilMs) {
          long remainSec = Math.max(1L, (breaker.openUntilMs - now + 999L) / 1000L);
          return FetchResult.failure(503, request.url(), 0L,
              "主机 " + host + " 熔断保护中（OPEN），预计 " + remainSec + "s 后进入半开探测");
        }
        breaker.state = CircuitState.HALF_OPEN;
      }
    }

    // 2. 无锁执行下层抓取链
    FetchResult result = delegate.fetch(request);
    // 仅网络/超时异常（0）与 5xx 计为源站不可用故障，4xx 客户端或策略阻断不触发主机熔断
    boolean outage = !result.isOk() && !result.notModified()
        && (result.statusCode() == 0 || result.statusCode() >= 500);

    // 3. 后置状态收敛：HALF_OPEN 一次失败即重新跳闸，CLOSED 需累计达阈值
    synchronized (breaker) {
      if (outage) {
        breaker.consecutiveFailures++;
        if (breaker.state == CircuitState.HALF_OPEN || breaker.consecutiveFailures >= failureThreshold) {
          breaker.state = CircuitState.OPEN;
          breaker.openUntilMs = clockMs.getAsLong() + cooldownMs;
          breaker.totalTrips++;
        }
      } else {
        breaker.consecutiveFailures = 0;
        breaker.state = CircuitState.CLOSED;
        breaker.openUntilMs = 0L;
      }
    }
    return result;
  }

  /** 手动复位所有主机熔断器至 {@code CLOSED}（保留历史 {@code totalTrips} 统计）。 */
  public void resetAll() {
    for (HostBreaker b : breakers.values()) {
      synchronized (b) {
        b.state = CircuitState.CLOSED;
        b.consecutiveFailures = 0;
        b.openUntilMs = 0L;
      }
    }
  }

  /** 按主机名顺序导出全部熔断状态快照（冷却期已过但尚未探测的 {@code OPEN} 主机展示为 {@code HALF_OPEN}）。 */
  public Map<String, HostCircuitSnapshot> snapshots() {
    long now = clockMs.getAsLong();
    Map<String, HostCircuitSnapshot> out = new LinkedHashMap<>();
    breakers.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(entry -> {
          HostBreaker b = entry.getValue();
          synchronized (b) {
            CircuitState effective = (b.state == CircuitState.OPEN && now >= b.openUntilMs)
                ? CircuitState.HALF_OPEN
                : b.state;
            long rem = effective == CircuitState.OPEN ? Math.max(0L, b.openUntilMs - now) : 0L;
            out.put(entry.getKey(), new HostCircuitSnapshot(
                entry.getKey(), effective.name(), b.consecutiveFailures, b.totalTrips, rem));
          }
        });
    return out;
  }

  /** 提取小写主机名作为熔断隔离键，非法 URL 归入 {@code "unknown"}。 */
  private static String extractHost(String url) {
    try {
      String h = URI.create(url).getHost();
      return h == null ? "unknown" : h.toLowerCase(Locale.ROOT);
    } catch (Exception ex) {
      return "unknown";
    }
  }
}
