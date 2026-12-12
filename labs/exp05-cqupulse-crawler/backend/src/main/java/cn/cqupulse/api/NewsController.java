package cn.cqupulse.api;

import cn.cqupulse.config.CQUPulseProperties;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.export.ArticleExporter;
import cn.cqupulse.export.ArticleExporterRegistry;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.MediaRepository;
import cn.cqupulse.persistence.MediaRepository.MediaMeta;
import cn.cqupulse.persistence.ReaderRepository;
import cn.cqupulse.persistence.SourceRepository;
import cn.cqupulse.search.ArticleSearchQuery;
import cn.cqupulse.search.NewsSearchService;
import cn.cqupulse.search.NewsSearchService.SearchPage;
import cn.cqupulse.service.IcsCalendarExporter;
import cn.cqupulse.service.InsightsService;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 公开校园新闻阅读、全文检索、数据洞察、多格式导出与本地防盗链图片分发控制器（匿名免登录）。
 * 登录态自动使用 {@code user:{username}} 云端收藏空间，游客回退 {@code X-Client-Id}（书签端点已豁免 CSRF）；
 * 协同 {@link ArticleSearchQuery.Builder} 建造者、{@link ArticleExporterRegistry} 策略注册表与公开视图脱敏。
 */
@RestController
public final class NewsController {
  private final ArticleRepository articleRepository;
  private final SourceRepository sourceRepository;
  private final MediaRepository mediaRepository;
  private final NewsSearchService searchService;
  private final InsightsService insightsService;
  private final ArticleExporterRegistry exporterRegistry;
  /** 本地 SHA-256 图片缓存根目录，供 {@link #media(String)} 执行路径穿越防线校验。 */
  private final Path mediaDir;

  public NewsController(
      ArticleRepository articleRepository,
      SourceRepository sourceRepository,
      MediaRepository mediaRepository,
      NewsSearchService searchService,
      InsightsService insightsService,
      ArticleExporterRegistry exporterRegistry,
      CQUPulseProperties props) {
    this.articleRepository = articleRepository;
    this.sourceRepository = sourceRepository;
    this.mediaRepository = mediaRepository;
    this.searchService = searchService;
    this.insightsService = insightsService;
    this.exporterRegistry = exporterRegistry;
    this.mediaDir = props.mediaDirectory();
  }

  /**
   * 校内新闻复合检索与分页列表（支持 Lucene BM25 高亮、多维过滤与 {@code latest/relevance/event/oldest/merged} 排序）；
   * 仅返回轻量化卡片投影，不含长正文以节省带宽。
   */
  @GetMapping("/api/articles")
  public Map<String, Object> list(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "全部") String channel,
      @RequestParam(defaultValue = "ALL") String host,
      @RequestParam(defaultValue = "false") boolean onlyAttachments,
      @RequestParam(defaultValue = "false") boolean onlyEvents,
      @RequestParam(defaultValue = "false") boolean onlyBookmarked,
      @RequestParam(defaultValue = "latest") String sort,
      @RequestParam(defaultValue = "1") int page,
      @RequestParam(defaultValue = "10") int size,
      @RequestHeader(value = "X-Client-Id", required = false) String clientId,
      Authentication authentication) {
    // 统一解析收藏归属键：登录态优先映射为 user:{username}，匿名态回退浏览器 X-Client-Id
    String bookmarkOwner = resolveBookmarkOwner(authentication, clientId);
    ArticleSearchQuery query = ArticleSearchQuery.builder()
        .keyword(q)
        .channel(channel)
        .host(host)
        .onlyAttachments(onlyAttachments)
        .onlyEvents(onlyEvents)
        .onlyBookmarked(onlyBookmarked)
        .clientId(bookmarkOwner)
        .sort(sort)
        .page(page)
        .size(size)
        .build();
    SearchPage result = searchService.search(query);
    List<Long> bookmarks = articleRepository.bookmarkedIds(bookmarkOwner);

    // 列表接口仅投影卡片展示所需的摘要与元信息，避免把整篇 cleanHtml/rawHtmlSample 带入分页响应
    List<Map<String, Object>> cards = result.items().stream().map(hit -> {
      NewsArticle a = hit.article();
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", a.id());
      m.put("canonicalUrl", a.canonicalUrl());
      m.put("sourceCode", a.sourceCode());
      m.put("sourceName", a.sourceName());
      m.put("host", a.host());
      m.put("channel", a.channel());
      m.put("title", a.title());
      m.put("highlightedTitle", hit.highlightedTitle());
      m.put("author", a.author());
      m.put("publishedAt", a.publishedAt());
      m.put("summary", a.summary());
      m.put("highlightedSummary", hit.highlightedSummary());
      m.put("coverImageUrl", a.coverImageUrl());
      m.put("readMinutes", a.readMinutes());
      m.put("eventTimeText", a.eventTimeText());
      m.put("eventStartAt", a.eventStartAt());
      m.put("eventLocation", a.eventLocation());
      m.put("eventSpeaker", a.eventSpeaker());
      m.put("attachmentCount", a.attachmentCount());
      m.put("aliasCount", a.aliasCount());
      m.put("relevanceScore", hit.relevanceScore());
      m.put("bookmarked", bookmarks.contains(a.id()));
      return m;
    }).toList();

    Map<String, Object> body = new LinkedHashMap<>();
    body.put("items", cards);
    body.put("terms", result.terms());
    body.put("total", result.total());
    body.put("page", result.page());
    body.put("size", result.size());
    body.put("totalPages", result.totalPages());
    return body;
  }

  /**
   * 获取单篇新闻完整详情，聚合净化正文、原始对照样本、附件列表、跨站去重溯源别名、收藏态与日程导出标志（不存在返回 404）。
   */
  @GetMapping("/api/articles/{id}")
  public Map<String, Object> detail(@PathVariable long id,
      @RequestHeader(value = "X-Client-Id", required = false) String clientId,
      Authentication authentication) {
    NewsArticle article = articleRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "ARTICLE_NOT_FOUND", "未找到指定的新闻文章。"));
    String bookmarkOwner = resolveBookmarkOwner(authentication, clientId);
    List<Long> bookmarks = articleRepository.bookmarkedIds(bookmarkOwner);
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("article", article);
    out.put("attachments", articleRepository.findAttachments(id));
    out.put("aliases", articleRepository.findAliases(id));
    out.put("bookmarked", bookmarks.contains(id));
    // 含解析出的活动时间或归属「学术预告」频道的文章均支持导出 .ics 日程
    out.put("hasCalendarEvent", article.eventTimeText() != null || "学术预告".equals(article.channel()));
    return out;
  }

  /**
   * 导出单篇文章对应的 RFC 5545 {@code .ics} 日历文件（不存在返回 404）。
   */
  @GetMapping(value = "/api/articles/{id}/ics", produces = "text/calendar; charset=UTF-8")
  public ResponseEntity<byte[]> exportIcs(@PathVariable long id) {
    NewsArticle article = articleRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "ARTICLE_NOT_FOUND", "未找到指定的新闻文章。"));
    String ics = IcsCalendarExporter.exportArticleEvent(article);
    // 文件名遵循 RFC 5987 UTF-8 编码，避免不同浏览器下载中文文件名乱码
    String safeName = URLEncoder.encode("CQUPulse-日程-" + article.id() + ".ics", StandardCharsets.UTF_8);
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + safeName)
        .contentType(MediaType.parseMediaType("text/calendar; charset=UTF-8"))
        .body(ics.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 切换文章收藏状态（免登录且豁免 CSRF）；登录态写入 {@code user:{username}}，
   * 游客须通过 {@code X-Client-Id} 提供 ≤64 字符标识（后续登录自动合并至云端）。
   */
  @PostMapping("/api/articles/{id}/bookmark")
  public Map<String, Object> toggleBookmark(@PathVariable long id,
      @RequestHeader(value = "X-Client-Id", required = false) String clientId,
      Authentication authentication) {
    String bookmarkOwner = resolveBookmarkOwner(authentication, clientId);
    // 限制收藏标识长度 ≤64，与 reader_bookmark.client_id 列宽对齐并拦截非法空/超长请求头
    if (bookmarkOwner == null || bookmarkOwner.isBlank() || bookmarkOwner.length() > 64) {
      throw new ApiException(400, "INVALID_CLIENT_ID", "缺少有效的收藏标识。");
    }
    articleRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "ARTICLE_NOT_FOUND", "未找到指定的新闻文章。"));
    boolean saved = articleRepository.toggleBookmark(bookmarkOwner.trim(), id, LocalDateTime.now());
    return Map.of("articleId", id, "bookmarked", saved);
  }

  /**
   * 解析收藏归属键：登录态隔离至 {@code user:{username}}，匿名态回退 {@code X-Client-Id} 避免命名空间碰撞。
   */
  private static String resolveBookmarkOwner(Authentication auth, String clientId) {
    if (auth != null && auth.isAuthenticated() && !"anonymousUser".equals(auth.getPrincipal())) {
      return ReaderRepository.userBookmarkKey(auth.getName());
    }
    return clientId;
  }

  /**
   * 基于关键词/语义特征推荐与当前文章最相关的校内新闻（{@code limit} 钳制 1~8，源文章不存在返回 404）。
   */
  @GetMapping("/api/articles/{id}/related")
  public List<InsightsService.RelatedItem> related(@PathVariable long id,
      @RequestParam(defaultValue = "4") int limit) {
    NewsArticle article = articleRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "ARTICLE_NOT_FOUND", "未找到指定的新闻文章。"));
    return insightsService.relatedArticles(article, Math.min(8, Math.max(1, limit)));
  }

  /**
   * 校园资讯数据洞察看板聚合接口（频道分布、发布趋势、热词云与跨站去重案例）。
   */
  @GetMapping("/api/articles/analytics")
  public Map<String, Object> analytics() {
    return insightsService.buildAnalytics();
  }

  /**
   * 搜索框实时输入联想建议接口（热词前缀补全与高匹配标题推荐）。
   */
  @GetMapping("/api/articles/suggest")
  public NewsSearchService.SuggestResult suggest(
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "6") int limit) {
    return searchService.suggest(q, limit);
  }

  /**
   * 输出标准 RSS 2.0 订阅源（支持按频道过滤，最多 30 篇），复用策略注册表中的 {@code rss} 导出器。
   */
  @GetMapping(value = "/api/articles/rss.xml", produces = "application/rss+xml; charset=UTF-8")
  public ResponseEntity<byte[]> rssFeed(@RequestParam(defaultValue = "全部") String channel) {
    ArticleSearchQuery query = ArticleSearchQuery.builder()
        .channel(channel)
        .page(1)
        .size(30)
        .build();
    List<NewsArticle> items = searchService.search(query).items().stream()
        .map(NewsSearchService.SearchHit::article).toList();
    ArticleExporter rss = exporterRegistry.resolve("rss");
    return ResponseEntity.ok()
        // 设置 5 分钟缓存，缓解外部 RSS 阅读器高频轮询压力
        .cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES))
        .contentType(MediaType.parseMediaType(rss.contentType()))
        .body(rss.export(items));
  }

  /**
   * 批量导出近期 20 场校园学术讲座与活动日程合集（RFC 5545 {@code .ics}）。
   */
  @GetMapping(value = "/api/articles/events.ics", produces = "text/calendar; charset=UTF-8")
  public ResponseEntity<byte[]> exportAllEventsIcs() {
    List<NewsArticle> events = articleRepository.findUpcomingEvents(20);
    String ics = IcsCalendarExporter.exportBatchEvents(events);
    String safeName = URLEncoder.encode("CQUPulse-重庆大学学术日程合集.ics", StandardCharsets.UTF_8);
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + safeName)
        .contentType(MediaType.parseMediaType("text/calendar; charset=UTF-8"))
        .body(ics.getBytes(StandardCharsets.UTF_8));
  }

  /**
   * 按当前检索条件导出最多 100 条结构化数据（通过策略注册表路由 {@code csv/json/ics/rss}，
   * 其中 CSV 导出器内置 UTF-8 BOM 与公式注入防御）。
   */
  @GetMapping("/api/articles/export")
  public ResponseEntity<byte[]> exportFiltered(
      @RequestParam(defaultValue = "csv") String format,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "全部") String channel,
      @RequestParam(defaultValue = "ALL") String host,
      @RequestParam(defaultValue = "false") boolean onlyAttachments,
      @RequestParam(defaultValue = "false") boolean onlyEvents,
      @RequestParam(defaultValue = "latest") String sort) {
    // 导出复用检索条件并硬性限制上限 100 条，防止单次大导出造成过高内存与响应开销
    ArticleSearchQuery query = ArticleSearchQuery.builder()
        .keyword(q)
        .channel(channel)
        .host(host)
        .onlyAttachments(onlyAttachments)
        .onlyEvents(onlyEvents)
        .sort(sort)
        .page(1)
        .size(100)
        .build();
    List<NewsArticle> items = searchService.search(query).items().stream()
        .map(NewsSearchService.SearchHit::article).toList();
    // 策略+注册表模式：新增导出格式无需在此增写 if/else 分支
    ArticleExporter exporter = exporterRegistry.resolve(format);
    String name = URLEncoder.encode("CQUPulse-校内新闻导出." + exporter.fileExtension(), StandardCharsets.UTF_8);
    return ResponseEntity.ok()
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + name)
        .contentType(MediaType.parseMediaType(exporter.contentType()))
        .body(exporter.export(items));
  }

  /**
   * 首页侧栏亮点聚合：一次性下发 Top 12 校园热词、近期 8 场学术日程、频道计数与全库汇总指标。
   */
  @GetMapping("/api/articles/highlights")
  public Map<String, Object> highlights() {
    List<Map<String, Object>> events = articleRepository.findUpcomingEvents(8).stream().map(a -> {
      Map<String, Object> m = new LinkedHashMap<>();
      m.put("id", a.id());
      m.put("title", a.title());
      m.put("channel", a.channel());
      m.put("sourceName", a.sourceName());
      m.put("eventTimeText", a.eventTimeText());
      m.put("eventStartAt", a.eventStartAt());
      m.put("eventLocation", a.eventLocation());
      m.put("eventSpeaker", a.eventSpeaker());
      m.put("publishedAt", a.publishedAt());
      return m;
    }).toList();

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("hotTerms", searchService.topHotTerms(12));
    out.put("upcomingEvents", events);
    out.put("channelCounts", articleRepository.countByChannel());
    out.put("totalArticles", articleRepository.totalArticles());
    out.put("totalMergedAliases", articleRepository.totalMergedAliases());
    out.put("totalAttachments", articleRepository.totalAttachments());
    out.put("totalCachedImages", mediaRepository.countAssets());
    return out;
  }

  /**
   * 公开数据源频道清单（已脱敏内部抓取策略、列表 URL 与 ETag 等运维字段）。
   */
  @GetMapping("/api/sources/public")
  public List<Map<String, Object>> publicSources() {
    return sourceRepository.findAll().stream().map(this::publicSourceView).toList();
  }

  /**
   * 本地防盗链图片内容寻址分发接口（按 64 位 SHA-256 哈希读取本地磁盘缓存），
   * 经格式正则与目录归一化双重路径穿越校验后下发 7 天不可变强缓存。
   */
  @GetMapping("/api/media/{sha256}")
  public ResponseEntity<Resource> media(@PathVariable String sha256) throws IOException {
    // 第一道防线：严格限制 64 位小写 Hex，杜绝 "../" 或非法后缀注入
    if (!sha256.matches("^[0-9a-f]{64}$")) {
      throw new ApiException(400, "INVALID_MEDIA_HASH", "非法的媒体文件标识。");
    }
    MediaMeta meta = mediaRepository.findByHash(sha256)
        .orElseThrow(() -> new ApiException(404, "MEDIA_NOT_FOUND", "缓存图片不存在。"));
    // 第二道防线：归一化路径并断言严格落于 mediaDir 目录树之下（防 Path Traversal）
    Path file = mediaDir.resolve(meta.sha256() + "." + meta.fileExt()).normalize();
    if (!file.startsWith(mediaDir) || !Files.exists(file)) {
      throw new ApiException(404, "MEDIA_FILE_MISSING", "缓存图片文件缺失。");
    }
    byte[] bytes = Files.readAllBytes(file);
    return ResponseEntity.ok()
        // SHA-256 内容寻址具备不可变性，可安全下发 7 天强缓存显著降低带宽与磁盘读取
        .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
        .contentType(MediaType.parseMediaType(meta.contentType()))
        .body(new ByteArrayResource(bytes));
  }

  /**
   * 将 {@link CrawlSource} 裁剪为公开视图，隐藏内部抓取间隔、上限、列表 URL 与 ETag/Last-Modified 等运维字段。
   */
  private Map<String, Object> publicSourceView(CrawlSource s) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("code", s.code());
    m.put("name", s.name());
    m.put("siteName", s.siteName());
    m.put("host", s.host());
    m.put("category", s.category());
    m.put("enabled", s.enabled());
    m.put("complianceDemo", s.complianceDemo());
    m.put("lastStatus", s.lastStatus());
    m.put("lastCrawledAt", s.lastCrawledAt());
    m.put("lastHealthScore", s.lastHealthScore());
    return m;
  }
}
