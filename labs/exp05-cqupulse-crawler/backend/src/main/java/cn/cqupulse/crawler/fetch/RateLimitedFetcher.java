package cn.cqupulse.crawler.fetch;

import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按主机维度隔离的礼貌限流装饰器（GoF 装饰器模式 — 第 2 层，紧邻 {@link JdkHttpFetcher} 之外）。
 * 位于条件请求与重试之内，保证每次实际出网（含失败重试与图片下载）均遵守最小请求间隔；
 * 采用按主机名分片锁仅串行化同主机节拍等待，跨站点并发互不阻塞，且网络 I/O 在同步块外执行。
 */
public final class RateLimitedFetcher implements HttpFetcher {
  private final HttpFetcher delegate;
  private final long defaultMinIntervalMs;
  /** 按小写主机名分片的同步锁，避免全局锁导致跨站点采集串行化 */
  private final Map<String, Object> hostLocks = new ConcurrentHashMap<>();
  private final Map<String, Long> lastRequestAt = new ConcurrentHashMap<>();

  public RateLimitedFetcher(HttpFetcher delegate, long defaultMinIntervalMs) {
    this.delegate = delegate;
    this.defaultMinIntervalMs = Math.max(0L, defaultMinIntervalMs);
  }

  /** 对同主机执行最小间隔节拍等待后再放行；休眠期间被中断则恢复标记并短路失败。 */
  @Override
  public FetchResult fetch(FetchRequest request) {
    long interval = request.minIntervalMs() > 0 ? request.minIntervalMs() : defaultMinIntervalMs;
    String host = extractHost(request.url());
    if (interval > 0 && host != null) {
      Object lock = hostLocks.computeIfAbsent(host, k -> new Object());
      // 仅在同主机节拍等待与时间槽登记期间持锁，释放锁后再执行真实 HTTP I/O
      synchronized (lock) {
        long now = System.currentTimeMillis();
        Long last = lastRequestAt.get(host);
        if (last != null) {
          long wait = interval - (now - last);
          if (wait > 0) {
            try {
              Thread.sleep(wait);
            } catch (InterruptedException ex) {
              Thread.currentThread().interrupt();
              return FetchResult.failure(0, request.url(), 0, "限流等待被中断");
            }
          }
        }
        // 以本次实际放行时刻起算下一次同主机冷却间隔
        lastRequestAt.put(host, System.currentTimeMillis());
      }
    }
    return delegate.fetch(request);
  }

  /** 提取小写主机名作为分片键；非法 URL 返回 {@code null} 交由下层 SSRF 守卫拦截。 */
  private static String extractHost(String url) {
    try {
      String h = URI.create(url).getHost();
      return h == null ? null : h.toLowerCase(Locale.ROOT);
    } catch (Exception ex) {
      return null;
    }
  }
}
