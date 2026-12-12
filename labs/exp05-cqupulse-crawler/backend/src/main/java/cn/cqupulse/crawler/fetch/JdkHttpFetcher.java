package cn.cqupulse.crawler.fetch;

import cn.cqupulse.crawler.guard.GuardResult;
import cn.cqupulse.crawler.guard.SsrfUrlGuard;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于 JDK 17 {@link HttpClient} 的基础抓取实现（GoF 装饰器模式 — ConcreteComponent，第 1 层）。
 * 配合 {@code Redirect.NEVER} 手动跟随最多 {@value #MAX_REDIRECTS} 跳重定向并对每跳复核 {@link SsrfUrlGuard} 防 SSRF 跳转绕过；
 * 内置有界流读取防 OOM（超限返 413）、响应头/HTML meta 双层字符集嗅探及 RFC 7231 {@code Retry-After} 解析。
 */
public final class JdkHttpFetcher implements HttpFetcher {
  /** 允许手动跟随的最大重定向跳数，防死循环与跳转放大攻击 */
  private static final int MAX_REDIRECTS = 3;
  /** 从 Content-Type 响应头或 HTML 头部 meta 中提取字符集的正则 */
  private static final Pattern CHARSET_PATTERN = Pattern.compile("charset=([\\w-]+)", Pattern.CASE_INSENSITIVE);

  private final HttpClient client;
  private final SsrfUrlGuard ssrfGuard;
  private final String userAgent;
  private final Duration readTimeout;
  private final int maxHtmlBytes;
  private final int maxBinaryBytes;

  /**
   * 构造底层抓取器（{@code client} 须配置 {@code Redirect.NEVER}；超时与体积上限分别钳制为 >=2s / 64KB / 256KB）。
   */
  public JdkHttpFetcher(HttpClient client, SsrfUrlGuard ssrfGuard, String userAgent,
      int readTimeoutMs, int maxHtmlBytes, int maxBinaryBytes) {
    this.client = client;
    this.ssrfGuard = ssrfGuard;
    this.userAgent = userAgent;
    this.readTimeout = Duration.ofMillis(Math.max(2000, readTimeoutMs));
    this.maxHtmlBytes = Math.max(65_536, maxHtmlBytes);
    this.maxBinaryBytes = Math.max(262_144, maxBinaryBytes);
  }

  /** 执行带逐跳 SSRF 校验、条件请求透传与有界流读取的 HTTP GET；所有异常均封装为状态码结果（中断时恢复线程标记）。 */
  @Override
  public FetchResult fetch(FetchRequest request) {
    long start = System.nanoTime();
    String currentUrl = request.url();
    for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
      // 安全不变量：初始请求及每一跳重定向目标都必须复核 SSRF 白名单与内网 IP
      GuardResult guard = ssrfGuard.check(currentUrl);
      if (!guard.allowed()) {
        return FetchResult.failure(403, currentUrl, elapsed(start), guard.reason());
      }
      try {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(currentUrl))
            .timeout(readTimeout)
            .header("User-Agent", userAgent)
            .header("Accept", request.binary()
                ? "image/*,*/*;q=0.8"
                : "text/html,application/xhtml+xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .GET();
        if (request.etag() != null && !request.etag().isBlank()) {
          builder.header("If-None-Match", request.etag());
        }
        if (request.lastModified() != null && !request.lastModified().isBlank()) {
          builder.header("If-Modified-Since", request.lastModified());
        }

        // 流式接收响应体配合有界读取，避免未知超大文件直接打满堆内存
        HttpResponse<InputStream> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        int status = response.statusCode();
        String etag = response.headers().firstValue("ETag").orElse(null);
        String lastMod = response.headers().firstValue("Last-Modified").orElse(null);
        String contentType = response.headers().firstValue("Content-Type").orElse("");

        // 304 Not Modified：排空响应流归还 Keep-Alive 连接池，保留有效验证头
        if (status == 304) {
          drainQuietly(response.body());
          return FetchResult.notModified(currentUrl, etag != null ? etag : request.etag(),
              lastMod != null ? lastMod : request.lastModified(), elapsed(start));
        }
        // 手动跟随 3xx 重定向：解析相对 Location 并在下一轮循环重新执行 SSRF 校验
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
          drainQuietly(response.body());
          String location = response.headers().firstValue("Location").orElse(null);
          if (location == null || location.isBlank()) {
            return FetchResult.failure(status, currentUrl, elapsed(start), "重定向缺少 Location 头");
          }
          currentUrl = URI.create(currentUrl).resolve(location.trim()).toString();
          continue;
        }
        // 按 HTML/二进制套用差异化内存保护上限，超限中止并返回 413
        int limit = request.binary() ? maxBinaryBytes : maxHtmlBytes;
        byte[] bytes = readBounded(response.body(), limit);
        if (bytes == null) {
          return FetchResult.failure(413, currentUrl, elapsed(start), "响应体超出安全大小上限 (" + limit + " bytes)");
        }
        if (status >= 200 && status < 300) {
          // HTML 模式解码后不再持有原始字节数组，降低内存驻留
          String text = request.binary() ? "" : new String(bytes, detectCharset(contentType, bytes));
          return new FetchResult(status, currentUrl, contentType, etag, lastMod, text,
              request.binary() ? bytes : new byte[0], false, elapsed(start), null);
        }
        // 透传服务端 Retry-After 退避窗口供上层 RetryableFetcher 优先遵循
        long retryAfterMs = parseRetryAfterMs(response.headers().firstValue("Retry-After").orElse(null));
        return FetchResult.failureWithRetryAfter(
            status, currentUrl, elapsed(start), "目标站点返回 HTTP " + status, retryAfterMs);
      } catch (InterruptedException ex) {
        // 恢复中断标记，确保停机或任务取消能够及时生效
        Thread.currentThread().interrupt();
        return FetchResult.failure(0, currentUrl, elapsed(start), "抓取被中断");
      } catch (Exception ex) {
        return FetchResult.failure(0, currentUrl, elapsed(start), ex.getClass().getSimpleName() + ": " + ex.getMessage());
      }
    }
    return FetchResult.failure(310, currentUrl, elapsed(start), "重定向次数超出安全上限");
  }

  /** 有界流读取：超过 {@code maxBytes} 立即中止返回 {@code null}，try-with-resources 确保关闭底层流。 */
  private static byte[] readBounded(InputStream in, int maxBytes) throws Exception {
    try (in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buf = new byte[8192];
      int total = 0;
      int n;
      while ((n = in.read(buf)) != -1) {
        total += n;
        if (total > maxBytes) return null;
        out.write(buf, 0, n);
      }
      return out.toByteArray();
    }
  }

  /** 排空 304/3xx 残留响应体（最多 1KB）并关闭流，确保 Keep-Alive 连接干净归还连接池。 */
  private static void drainQuietly(InputStream in) {
    if (in == null) return;
    try (in) {
      in.readNBytes(1024);
    } catch (Exception ignored) {
    }
  }

  /** 解析 RFC 7231 {@code Retry-After}（整数秒数或 RFC 1123 日期）为等待毫秒数；缺失/非法/过期返回 {@code 0L}。 */
  static long parseRetryAfterMs(String header) {
    if (header == null || header.isBlank()) return 0L;
    String trimmed = header.trim();
    try {
      long seconds = Long.parseLong(trimmed);
      return Math.max(0L, seconds * 1000L);
    } catch (NumberFormatException ignored) {
      try {
        ZonedDateTime target = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
        return Math.max(0L, target.toInstant().toEpochMilli() - System.currentTimeMillis());
      } catch (Exception ignored2) {
        return 0L;
      }
    }
  }

  /** 双层字符集探测：依次读取响应头 {@code Content-Type}、头部 1KB HTML meta 声明，均缺失时回退 UTF-8（兼容 GBK 站群）。 */
  private static Charset detectCharset(String contentType, byte[] bytes) {
    if (contentType != null) {
      Matcher m = CHARSET_PATTERN.matcher(contentType);
      if (m.find()) {
        try {
          return Charset.forName(m.group(1));
        } catch (Exception ignored) {
        }
      }
    }
    // 单字节无损 ISO-8859-1 仅扫描前 1KB 覆盖 <head><meta>，避免拷贝整页
    String head = new String(bytes, 0, Math.min(bytes.length, 1024), StandardCharsets.ISO_8859_1);
    Matcher m = CHARSET_PATTERN.matcher(head);
    if (m.find()) {
      try {
        return Charset.forName(m.group(1));
      } catch (Exception ignored) {
      }
    }
    return StandardCharsets.UTF_8;
  }

  /** 基于单调时钟 {@link System#nanoTime()} 计算耗时，不受系统校时跳变影响。 */
  private static long elapsed(long startNano) {
    return (System.nanoTime() - startNano) / 1_000_000L;
  }
}
