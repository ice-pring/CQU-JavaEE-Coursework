package cn.cqupulse.crawler.fetch;

/**
 * 不可变 HTTP 抓取请求值对象，在五层 {@link HttpFetcher} 装饰器链中逐层透传或增强。
 *
 * @param minIntervalMs 同主机最小礼貌间隔（毫秒）；{@code <= 0} 时回退限流装饰器默认值
 * @param binary        {@code false} 为 HTML 文本解码模式；{@code true} 为图片等二进制模式（绕过条件头缓存并套用独立字节上限）
 */
public record FetchRequest(
    String url,
    String etag,
    String lastModified,
    long minIntervalMs,
    boolean binary) {

  /** 构造携带历史 {@code ETag}/{@code Last-Modified} 验证器的 HTML 增量探测请求。 */
  public static FetchRequest html(String url, String etag, String lastModified, long minIntervalMs) {
    return new FetchRequest(url, etag, lastModified, minIntervalMs, false);
  }

  /** 构造常规 HTML 请求（经过 {@link ConditionalGetFetcher} 时仍会自动尝试从内存缓存补全验证器）。 */
  public static FetchRequest html(String url, long minIntervalMs) {
    return new FetchRequest(url, null, null, minIntervalMs, false);
  }

  /** 构造二进制资源抓取请求（用于本地图片缓存，绕过条件头缓存并套用 {@code maxBinaryBytes} 上限）。 */
  public static FetchRequest binary(String url, long minIntervalMs) {
    return new FetchRequest(url, null, null, minIntervalMs, true);
  }
}
