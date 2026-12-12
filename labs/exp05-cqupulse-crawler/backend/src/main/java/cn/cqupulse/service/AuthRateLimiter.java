package cn.cqupulse.service;

import cn.cqupulse.api.ApiException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 认证防暴力破解滑动时间窗限流器（OWASP Authentication Rate Limiting）。
 * 按客户端键统计窗口内连续失败次数，超限抛出 HTTP 429 并附剩余冷却秒数；认证成功即清空计数桶。
 */
public final class AuthRateLimiter {
  private final int maxFailures;
  private final long windowMs;
  /** 可注入时间源（默认系统挂钟，便于单测注入可控模拟时钟） */
  private final LongSupplier clockMs;
  private final Map<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

  public AuthRateLimiter(int maxFailures, long windowMs) {
    this(maxFailures, windowMs, System::currentTimeMillis);
  }

  /** 构造限流器（{@code maxFailures >= 3}，{@code windowMs >= 10_000ms}）。 */
  public AuthRateLimiter(int maxFailures, long windowMs, LongSupplier clockMs) {
    this.maxFailures = Math.max(3, maxFailures);
    this.windowMs = Math.max(10_000L, windowMs);
    this.clockMs = clockMs;
  }

  /** 校验当前客户端是否允许尝试认证；达上限时抛出 HTTP 429 {@code RATE_LIMITED}。 */
  public void checkAllowed(String key) {
    if (key == null || key.isBlank()) return;
    Deque<Long> q = buckets.get(key);
    if (q == null) return;
    long now = clockMs.getAsLong();
    // 细粒度按桶加锁，避免不同客户端之间互相阻塞
    synchronized (q) {
      prune(q, now);
      if (q.size() >= maxFailures) {
        // 向上取整计算距离最早一次失败滑出窗口的剩余冷却秒数（最小 1 秒）
        long retrySec = Math.max(1L, (q.peekFirst() + windowMs - now + 999L) / 1000L);
        throw new ApiException(429, "RATE_LIMITED",
            "短时间内认证失败次数过多，请 " + retrySec + " 秒后重试。");
      }
    }
  }

  /** 记录一次认证失败并惰性淘汰窗口外历史记录。 */
  public void recordFailure(String key) {
    if (key == null || key.isBlank()) return;
    Deque<Long> q = buckets.computeIfAbsent(key, k -> new ArrayDeque<>());
    long now = clockMs.getAsLong();
    synchronized (q) {
      prune(q, now);
      q.addLast(now);
    }
  }

  /** 认证成功后移除该客户端失败计数桶并释放内存。 */
  public void recordSuccess(String key) {
    if (key != null) buckets.remove(key);
  }

  /** 淘汰队列头部早于 {@code now - windowMs} 的记录（调用方须已持有 {@code q} 锁）。 */
  private void prune(Deque<Long> q, long now) {
    long cutoff = now - windowMs;
    while (!q.isEmpty() && q.peekFirst() <= cutoff) {
      q.pollFirst();
    }
  }
}
