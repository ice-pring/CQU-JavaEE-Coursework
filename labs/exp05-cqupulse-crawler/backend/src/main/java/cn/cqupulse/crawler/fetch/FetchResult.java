package cn.cqupulse.crawler.fetch;

/**
 * 不可变 HTTP 抓取响应值对象，统一封装 2xx 内容、304/验证头未变短路、安全策略阻断（403/413/310/503）及可重试故障。
 *
 * @param statusCode   HTTP 状态码；本地网络异常或中断约定为 {@code 0}
 * @param retryAfterMs 服务端 {@code Retry-After} 建议等待毫秒数，未提供时为 {@code 0}
 */
public record FetchResult(
    int statusCode,
    String finalUrl,
    String contentType,
    String etag,
    String lastModified,
    String bodyText,
    byte[] bodyBytes,
    boolean notModified,
    long elapsedMs,
    String error,
    long retryAfterMs) {

  /** 兼容构造函数（默认 {@code retryAfterMs = 0L}）。 */
  public FetchResult(
      int statusCode,
      String finalUrl,
      String contentType,
      String etag,
      String lastModified,
      String bodyText,
      byte[] bodyBytes,
      boolean notModified,
      long elapsedMs,
      String error) {
    this(statusCode, finalUrl, contentType, etag, lastModified, bodyText, bodyBytes, notModified, elapsedMs, error, 0L);
  }

  /** 是否为无错 2xx 响应；注意 HTTP 304 返回 {@code false}，调用方应先判 {@link #notModified()}。 */
  public boolean isOk() {
    return statusCode >= 200 && statusCode < 300 && error == null;
  }

  /** 构造 HTTP 304 Not Modified 短路结果，保留最新或原有验证器以刷新持久化记录。 */
  public static FetchResult notModified(String finalUrl, String etag, String lastModified, long elapsedMs) {
    return new FetchResult(304, finalUrl, "", etag, lastModified, "", new byte[0], true, elapsedMs, null, 0L);
  }

  /** 构造常规失败结果（约定状态码：0=网络/中断，310=重定向过多，403=SSRF，413=超限，503=熔断）。 */
  public static FetchResult failure(int statusCode, String finalUrl, long elapsedMs, String error) {
    return new FetchResult(statusCode, finalUrl, "", null, null, "", new byte[0], false, elapsedMs, error, 0L);
  }

  /** 构造携带服务端 {@code Retry-After} 退避建议的失败结果（负值钳制为 0），供 {@link RetryableFetcher} 优先采纳。 */
  public static FetchResult failureWithRetryAfter(
      int statusCode, String finalUrl, long elapsedMs, String error, long retryAfterMs) {
    return new FetchResult(statusCode, finalUrl, "", null, null, "", new byte[0], false, elapsedMs, error,
        Math.max(0L, retryAfterMs));
  }
}
