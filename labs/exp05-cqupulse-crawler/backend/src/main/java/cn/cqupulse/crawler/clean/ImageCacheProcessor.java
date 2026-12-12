package cn.cqupulse.crawler.clean;

import cn.cqupulse.crawler.fetch.FetchRequest;
import cn.cqupulse.crawler.fetch.FetchResult;
import cn.cqupulse.crawler.fetch.HttpFetcher;
import cn.cqupulse.persistence.MediaRepository;
import cn.cqupulse.persistence.MediaRepository.MediaMeta;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/**
 * 清洗责任链第 3 环：本地 SHA-256 图片防盗链缓存处理器（GoF 责任链模式 — ConcreteHandler）。
 * 复用五层 {@link HttpFetcher}（天然受 SSRF、限流、响应体上限与熔断约束）拉取封面及前 {@value #MAX_IMAGES_PER_ARTICLE} 张正文图，
 * 按源 URL 查库复用并按内容 SHA-256 落盘去重，改写为同源路径 {@code /api/media/{sha256}}；离线模式直接短路跳过。
 */
public final class ImageCacheProcessor implements ArticleProcessor {
  /** 单篇最多缓存正文图数量，防止图集新闻拖慢采集并控制本地存储占用 */
  private static final int MAX_IMAGES_PER_ARTICLE = 4;

  private final HttpFetcher fetcher;
  private final MediaRepository mediaRepository;
  private final Path mediaDir;

  public ImageCacheProcessor(HttpFetcher fetcher, MediaRepository mediaRepository, Path mediaDir) {
    this.fetcher = fetcher;
    this.mediaRepository = mediaRepository;
    this.mediaDir = mediaDir;
  }

  @Override
  public String name() {
    return "ImageCacheProcessor";
  }

  /** 在线模式下缓存封面及正文前 {@value #MAX_IMAGES_PER_ARTICLE} 张外链图并改写为同源代理路径。 */
  @Override
  public void process(CleaningContext context) {
    // 离线回放跳过网络拉图，保证确定性与零外网依赖
    if (!context.allowNetworkImageFetch()) return;
    if (context.coverImageUrl() != null && !context.coverImageUrl().isBlank()) {
      String cachedCover = cacheImage(context.coverImageUrl());
      if (cachedCover != null) {
        context.setCoverImageUrl(cachedCover);
      }
    }

    Document doc = Jsoup.parseBodyFragment(context.workingHtml(), context.parsed().url());
    int count = 0;
    for (Element img : doc.select("img[src]")) {
      if (count >= MAX_IMAGES_PER_ARTICLE) break;
      String src = img.attr("src").trim();
      // 已改写为本站代理路径的图片不再重复抓取
      if (src.startsWith("/api/media/")) continue;
      String cached = cacheImage(src);
      if (cached != null) {
        img.attr("src", cached);
        // 无封面图时提升首张成功缓存的正文图作为列表封面
        if (context.coverImageUrl() == null || context.coverImageUrl().isBlank()) {
          context.setCoverImageUrl(cached);
        }
        count++;
      }
    }
    context.setWorkingHtml(doc.body().html().trim());
  }

  /**
   * 缓存单张远端图片并返回同源路径 {@code /api/media/{sha256}}；失败或非白名单栅格图返回 {@code null} 以保留原地址。
   */
  private String cacheImage(String imageUrl) {
    if (imageUrl == null || !(imageUrl.startsWith("http://") || imageUrl.startsWith("https://"))) {
      return null;
    }
    // 一级去重：按源 URL 查库复用，避免重复网络请求
    Optional<MediaMeta> existing = mediaRepository.findByOriginUrl(imageUrl);
    if (existing.isPresent()) {
      return "/api/media/" + existing.get().sha256();
    }
    FetchResult result = fetcher.fetch(FetchRequest.binary(imageUrl, 250));
    if (!result.isOk() || result.bodyBytes().length == 0) {
      return null;
    }
    // 仅允许栅格图片，拒绝 SVG（防内嵌脚本 XSS）及未知二进制落盘
    String ct = result.contentType() == null ? "" : result.contentType().toLowerCase(Locale.ROOT);
    String ext = detectImageExt(ct, imageUrl);
    if (ext == null) return null;

    try {
      // 二级去重（CAS）：按字节 SHA-256 命名，同图多链仅存一份
      String sha256 = sha256Hex(result.bodyBytes());
      Files.createDirectories(mediaDir);
      Path file = mediaDir.resolve(sha256 + "." + ext);
      if (!Files.exists(file)) {
        Files.write(file, result.bodyBytes());
      }
      String safeCt = ct.isBlank() ? "image/" + ("jpg".equals(ext) ? "jpeg" : ext) : ct.split(";")[0].trim();
      mediaRepository.saveIfAbsent(
          new MediaMeta(sha256, imageUrl, safeCt, ext, result.bodyBytes().length),
          LocalDateTime.now());
      return "/api/media/" + sha256;
    } catch (Exception ignored) {
      // 单图落盘失败静默降级保留原链接，不因局部图片故障中断整篇文章清洗
      return null;
    }
  }

  /** 依据 Content-Type（优先）或 URL 后缀识别合法栅格图扩展名，不合法返回 {@code null}。 */
  private static String detectImageExt(String contentType, String url) {
    if (contentType.contains("jpeg") || contentType.contains("jpg")) return "jpg";
    if (contentType.contains("png")) return "png";
    if (contentType.contains("webp")) return "webp";
    if (contentType.contains("gif")) return "gif";
    String lower = url.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpg";
    if (lower.endsWith(".png")) return "png";
    if (lower.endsWith(".webp")) return "webp";
    if (lower.endsWith(".gif")) return "gif";
    return null;
  }

  private static String sha256Hex(byte[] bytes) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    return HexFormat.of().formatHex(md.digest(bytes));
  }
}
