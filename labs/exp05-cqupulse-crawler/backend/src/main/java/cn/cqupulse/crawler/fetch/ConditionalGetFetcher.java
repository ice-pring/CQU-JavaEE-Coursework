package cn.cqupulse.crawler.fetch;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HTTP 条件请求增量省流装饰器（GoF 装饰器模式 — 第 3 层，位于 {@link RateLimitedFetcher} 之上、{@link RetryableFetcher} 之下）。
 * 维护内存级 URL → {@code (ETag, Last-Modified)} 缓存自动补全条件头以命中 304；
 * 若反向代理忽略条件头仍返 200 但响应验证器未变，则在客户端侧短路置 {@code notModified=true} 跳过重复解析。
 */
public final class ConditionalGetFetcher implements HttpFetcher {
  private record Validators(String etag, String lastModified) {}

  private final HttpFetcher delegate;
  private final Map<String, Validators> validatorCache = new ConcurrentHashMap<>();

  public ConditionalGetFetcher(HttpFetcher delegate) {
    this.delegate = delegate;
  }

  /** 对 HTML 请求补全条件头并维护验证器缓存；二进制图片请求直透（由 {@code ImageCacheProcessor} 自行持久化去重）。 */
  @Override
  public FetchResult fetch(FetchRequest request) {
    if (request.binary()) {
      return delegate.fetch(request);
    }
    // 调用方显式传入（如持久化记录）优先于进程内存缓存
    Validators cached = validatorCache.get(request.url());
    String etag = request.etag() != null ? request.etag() : (cached == null ? null : cached.etag());
    String lastMod = request.lastModified() != null ? request.lastModified() : (cached == null ? null : cached.lastModified());
    FetchRequest enriched = new FetchRequest(request.url(), etag, lastMod, request.minIntervalMs(), false);
    FetchResult result = delegate.fetch(enriched);
    // 仅在 2xx/304 且返回验证器时刷新缓存，防止错误响应覆盖有效凭证
    if ((result.isOk() || result.notModified()) && (result.etag() != null || result.lastModified() != null)) {
      validatorCache.put(request.url(), new Validators(result.etag(), result.lastModified()));
    }
    // 兼容部分反向代理忽略条件头返回 200 但 ETag/Last-Modified 一致的场景，客户端侧短路跳过解析
    if (result.isOk() && !result.notModified()) {
      boolean etagMatch = etag != null && !etag.isBlank() && etag.equals(result.etag());
      boolean lmMatch = lastMod != null && !lastMod.isBlank() && lastMod.equals(result.lastModified());
      if (etagMatch || lmMatch) {
        return new FetchResult(result.statusCode(), result.finalUrl(), result.contentType(),
            result.etag(), result.lastModified(), "", new byte[0], true, result.elapsedMs(), null);
      }
    }
    return result;
  }

  /** 主动驱逐指定 URL 的内存验证器缓存（用于强制全量刷新或测试重置）。 */
  public void evict(String url) {
    if (url != null) validatorCache.remove(url);
  }
}
