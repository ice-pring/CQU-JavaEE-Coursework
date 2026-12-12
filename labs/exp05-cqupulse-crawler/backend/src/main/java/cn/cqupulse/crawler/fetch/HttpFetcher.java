package cn.cqupulse.crawler.fetch;

/**
 * HTTP 抓取器统一接口（GoF 装饰器模式 — Component）。
 * 自内向外装配五层装饰器链：{@link JdkHttpFetcher}（逐跳 SSRF/有界流）→ {@link RateLimitedFetcher}（主机礼貌限流）→
 * {@link ConditionalGetFetcher}（条件请求 304）→ {@link RetryableFetcher}（退避重试）→ {@link CircuitBreakerFetcher}（三态熔断）。
 */
public interface HttpFetcher {
  /** 执行 HTTP GET 抓取；网络异常与安全拦截均封装为失败态 {@link FetchResult}，不会返回 {@code null}。 */
  FetchResult fetch(FetchRequest request);
}
