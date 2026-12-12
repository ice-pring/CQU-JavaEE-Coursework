package cn.cqupulse.crawler.fetch;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleSupplier;
import java.util.function.LongConsumer;

/**
 * 弹性退避重试装饰器（GoF 装饰器模式 — 第 4 层，位于 {@link ConditionalGetFetcher} 之上、{@link CircuitBreakerFetcher} 之下）。
 * 仅对网络故障（0）、429 与 5xx 重试（2xx/304/403/404/413 立即返回），耗尽后才向上层熔断器记为一次实质故障；
 * 退避优先采纳服务端 {@code Retry-After}（以 {@code maxBackoffMs} 封顶），否则执行封顶指数退避叠加 ±25% Jitter 防止惊群。
 */
public final class RetryableFetcher implements HttpFetcher {
  /** 单次退避封顶上限，防止异常 Retry-After 或大重试次数长时间阻塞工作线程 */
  private static final long DEFAULT_MAX_BACKOFF_MS = 15_000L;

  private final HttpFetcher delegate;
  private final int maxRetries;
  private final long baseBackoffMs;
  private final long maxBackoffMs;
  /** 可注入随机源与休眠器，便于单测确定性验证 Jitter 与退避计算 */
  private final DoubleSupplier randomUnit;
  private final LongConsumer sleeper;
  private final AtomicLong totalRetries = new AtomicLong();
  private final AtomicLong retryAfterHonored = new AtomicLong();

  public RetryableFetcher(HttpFetcher delegate, int maxRetries, long baseBackoffMs) {
    this(delegate, maxRetries, baseBackoffMs, DEFAULT_MAX_BACKOFF_MS,
        () -> ThreadLocalRandom.current().nextDouble(), RetryableFetcher::defaultSleep);
  }

  /** 支持注入随机源与休眠器的全参构造（{@code baseBackoffMs >= 10ms}，{@code maxBackoffMs >= baseBackoffMs}）。 */
  public RetryableFetcher(HttpFetcher delegate, int maxRetries, long baseBackoffMs, long maxBackoffMs,
      DoubleSupplier randomUnit, LongConsumer sleeper) {
    this.delegate = delegate;
    this.maxRetries = Math.max(0, maxRetries);
    this.baseBackoffMs = Math.max(10L, baseBackoffMs);
    this.maxBackoffMs = Math.max(this.baseBackoffMs, maxBackoffMs);
    this.randomUnit = randomUnit;
    this.sleeper = sleeper;
  }

  @Override
  public FetchResult fetch(FetchRequest request) {
    FetchResult last = null;
    for (int attempt = 0; attempt <= maxRetries; attempt++) {
      last = delegate.fetch(request);
      if (last.isOk() || last.notModified() || !isRetryable(last)) {
        return last;
      }
      if (attempt < maxRetries) {
        totalRetries.incrementAndGet();
        long delayMs = computeDelayMs(attempt, last.retryAfterMs());
        try {
          sleeper.accept(delayMs);
        } catch (RuntimeException ex) {
          // 还原 defaultSleep 包装的中断异常，确保外部取消/停机及时生效
          if (ex.getCause() instanceof InterruptedException) {
            Thread.currentThread().interrupt();
            return last;
          }
          throw ex;
        }
      }
    }
    return last;
  }

  /**
   * 计算第 {@code attempt} 次失败后的退避时长（毫秒，至少 1ms）：优先采用封顶 {@code Retry-After}，
   * 否则以 {@code shift <= 20} 防位移溢出计算封顶指数退避并乘以 {@code [0.75, 1.25]} Jitter 因子。
   */
  long computeDelayMs(int attempt, long retryAfterMs) {
    if (retryAfterMs > 0L) {
      retryAfterHonored.incrementAndGet();
      return Math.min(retryAfterMs, maxBackoffMs);
    }
    long shift = Math.min(20, Math.max(0, attempt));
    long exp = baseBackoffMs * (1L << shift);
    long capped = Math.min(exp, maxBackoffMs);
    // ±25% 随机抖动，打散多源同时失败导致的惊群重试
    double factor = 0.75 + Math.max(0.0, Math.min(1.0, randomUnit.getAsDouble())) * 0.50;
    return Math.max(1L, Math.min(maxBackoffMs, Math.round(capped * factor)));
  }

  /** 返回累计发起的重试总次数（监控指标）。 */
  public long totalRetries() {
    return totalRetries.get();
  }

  /** 返回累计采纳服务端 {@code Retry-After} 的次数（监控指标）。 */
  public long retryAfterHonored() {
    return retryAfterHonored.get();
  }

  private static void defaultSleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException ex) {
      throw new RuntimeException(ex);
    }
  }

  /** 仅网络异常（0）、限流（429）与 5xx 属于可重试临时故障。 */
  private static boolean isRetryable(FetchResult result) {
    return result.statusCode() == 0 || result.statusCode() == 429 || result.statusCode() >= 500;
  }
}
