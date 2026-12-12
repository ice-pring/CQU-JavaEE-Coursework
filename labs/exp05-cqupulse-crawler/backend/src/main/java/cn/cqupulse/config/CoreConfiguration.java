package cn.cqupulse.config;

import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.clean.FingerprintProcessor;
import cn.cqupulse.crawler.clean.ImageCacheProcessor;
import cn.cqupulse.crawler.clean.MetadataExtractProcessor;
import cn.cqupulse.crawler.clean.UrlNormalizeProcessor;
import cn.cqupulse.crawler.clean.XssSanitizeProcessor;
import cn.cqupulse.crawler.event.AuditLogListener;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.event.LuceneIndexSyncListener;
import cn.cqupulse.crawler.event.SseCrawlFeedListener;
import cn.cqupulse.crawler.event.SubscriptionAlertListener;
import cn.cqupulse.crawler.fetch.CircuitBreakerFetcher;
import cn.cqupulse.crawler.fetch.ConditionalGetFetcher;
import cn.cqupulse.crawler.fetch.HttpFetcher;
import cn.cqupulse.crawler.fetch.JdkHttpFetcher;
import cn.cqupulse.crawler.fetch.RateLimitedFetcher;
import cn.cqupulse.crawler.fetch.RetryableFetcher;
import cn.cqupulse.crawler.guard.RobotsPolicyGuard;
import cn.cqupulse.crawler.guard.SsrfUrlGuard;
import cn.cqupulse.crawler.parse.CQUMainSiteParser;
import cn.cqupulse.crawler.parse.CQUNewsPortalParser;
import cn.cqupulse.crawler.parse.SiteParser;
import cn.cqupulse.crawler.parse.SiteParserRegistry;
import cn.cqupulse.crawler.pipeline.LiveSiteCrawlPipeline;
import cn.cqupulse.crawler.pipeline.OfflineFixturePipeline;
import cn.cqupulse.export.ArticleExporter;
import cn.cqupulse.export.ArticleExporterRegistry;
import cn.cqupulse.export.CsvArticleExporter;
import cn.cqupulse.export.IcsArticleExporter;
import cn.cqupulse.export.JsonArticleExporter;
import cn.cqupulse.export.RssArticleExporter;
import cn.cqupulse.persistence.AdminRepository;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.Database;
import cn.cqupulse.persistence.JobRepository;
import cn.cqupulse.persistence.MediaRepository;
import cn.cqupulse.persistence.ReaderRepository;
import cn.cqupulse.persistence.SourceRepository;
import cn.cqupulse.search.ChineseTokenizer;
import cn.cqupulse.search.LuceneSearchIndex;
import cn.cqupulse.search.NewsSearchService;
import cn.cqupulse.service.ArticleExportService;
import cn.cqupulse.service.AuthRateLimiter;
import cn.cqupulse.service.CrawlOrchestratorService;
import cn.cqupulse.service.InsightsService;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spring IoC 核心装配根（Composition Root，启用 {@code proxyBeanMethods = false} 免除 CGLIB 代理）。
 * 显式编排 H2 仓储、五层 HTTP 抓取装饰器链、双站解析与四格式导出策略注册表、五步清洗责任链、
 * 观察者事件总线、双采集模板管道与启动预热引导。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CQUPulseProperties.class)
public class CoreConfiguration {

  // 一、持久化仓储层（H2 嵌入式数据库）

  /** 初始化 H2 数据库与本地媒体目录，停机时自动关闭连接池。 */
  @Bean(destroyMethod = "close")
  Database database(CQUPulseProperties props) throws IOException {
    Files.createDirectories(props.dataDirectory());
    Files.createDirectories(props.mediaDirectory());
    return new Database(props.dataDirectory().resolve("cqupulse"));
  }

  /** 创建数据源仓储并幂等播种默认校内源站。 */
  @Bean
  SourceRepository sourceRepository(Database db, CQUPulseProperties props) {
    SourceRepository repo = new SourceRepository(db);
    repo.seedDefaultSources(props.defaultMinIntervalMs());
    return repo;
  }

  @Bean
  JobRepository jobRepository(Database db) { return new JobRepository(db); }

  @Bean
  ArticleRepository articleRepository(Database db) { return new ArticleRepository(db); }

  @Bean
  MediaRepository mediaRepository(Database db) { return new MediaRepository(db); }

  @Bean
  ReaderRepository readerRepository(Database db) { return new ReaderRepository(db); }

  /** 装配管理员仓储前执行 {@code production-mode} 安全守卫，阻断默认演示口令上线。 */
  @Bean
  AdminRepository adminRepository(Database db, CQUPulseProperties props) {
    props.validateProductionSafety();
    AdminRepository repo = new AdminRepository(db);
    repo.ensureDefaultAdmin(props.adminUsername(), props.adminPassword(), LocalDateTime.now());
    return repo;
  }

  // 二、HTTP 客户端、安全守卫与五层抓取装饰器链（Decorator）

  /** 禁用自动重定向（{@code Redirect.NEVER}），所有跳转交由 {@link JdkHttpFetcher} 逐跳复查 SSRF 白名单。 */
  @Bean
  HttpClient crawlerHttpClient(CQUPulseProperties props) {
    return HttpClient.newBuilder()
        .connectTimeout(Duration.ofMillis(Math.max(2000, props.connectTimeoutMs())))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
  }

  /** SSRF 域名白名单与 DNS 私网/环回 IP 拦截守卫。 */
  @Bean
  SsrfUrlGuard ssrfUrlGuard(CQUPulseProperties props) {
    return new SsrfUrlGuard(props.allowedHostSuffix(), true);
  }

  /** RFC 9309 robots.txt 合规协议解析与缓存守卫。 */
  @Bean
  RobotsPolicyGuard robotsPolicyGuard(HttpClient client, CQUPulseProperties props, SsrfUrlGuard ssrfGuard) {
    return new RobotsPolicyGuard(client, props.userAgent(), ssrfGuard);
  }

  /**
   * 抓取装饰器链前四层（由内向外）：
   * 基础下载（逐跳 SSRF 重定向与响应体限额）→ 按域礼貌限流 → 304 条件请求 → Retry-After 与抖动指数退避重试（基数 400ms）。
   */
  @Bean
  RetryableFetcher retryableFetcher(HttpClient client, SsrfUrlGuard ssrfGuard, CQUPulseProperties props) {
    HttpFetcher base = new JdkHttpFetcher(
        client, ssrfGuard, props.userAgent(), props.readTimeoutMs(),
        props.maxResponseBytes(), props.maxImageBytes());
    HttpFetcher rateLimited = new RateLimitedFetcher(base, props.defaultMinIntervalMs());
    HttpFetcher conditional = new ConditionalGetFetcher(rateLimited);
    return new RetryableFetcher(conditional, props.maxRetries(), 400L);
  }

  /**
   * 抓取装饰器链最外层（{@code @Primary}）：单主机连续失败 4 次即触发 30 秒熔断隔离，避免雪崩重压校内站点。
   */
  @Bean
  @org.springframework.context.annotation.Primary
  CircuitBreakerFetcher httpFetcher(RetryableFetcher retryableFetcher) {
    return new CircuitBreakerFetcher(retryableFetcher, 4, 30_000L);
  }

  /** 登录防暴力破解滑动窗口限流器（5 分钟内最多允许连续失败 15 次）。 */
  @Bean
  AuthRateLimiter authRateLimiter() {
    return new AuthRateLimiter(15, 300_000L);
  }

  // 三、异构双站解析策略注册表（Strategy + Registry）

  /** 重庆大学官网（{@code www.cqu.edu.cn}）DOM 解析策略。 */
  @Bean
  SiteParser cquMainSiteParser() { return new CQUMainSiteParser(); }

  /** 重庆大学新闻网（{@code news.cqu.edu.cn}）DOM 解析策略。 */
  @Bean
  SiteParser cquNewsPortalParser() { return new CQUNewsPortalParser(); }

  /** 汇总全部 {@link SiteParser} Bean 构建按策略键路由的注册表。 */
  @Bean
  SiteParserRegistry siteParserRegistry(List<SiteParser> parsers) {
    return new SiteParserRegistry(parsers);
  }

  // 四、分词、Lucene BM25 索引与五步清洗责任链（Chain of Responsibility）

  @Bean
  ChineseTokenizer chineseTokenizer() { return new ChineseTokenizer(); }

  /** 启动时通过主键游标全量热重建 Lucene 内存倒排索引，停机自动释放句柄。 */
  @Bean(destroyMethod = "close")
  LuceneSearchIndex luceneSearchIndex(ChineseTokenizer tokenizer, ArticleRepository articleRepo) {
    LuceneSearchIndex index = new LuceneSearchIndex(tokenizer);
    index.rebuildFromRepository(articleRepo);
    return index;
  }

  /**
   * 五步内容清洗责任链（顺序敏感）：
   * 首步 XSS 净化确保后续仅处理安全 DOM → URL 归一化 → 图片本地化防盗链 → 元数据/日程抽取 → 终步计算 SHA-256 与 SimHash。
   */
  @Bean
  CleaningPipeline cleaningPipeline(HttpFetcher fetcher, MediaRepository mediaRepo,
      CQUPulseProperties props, ChineseTokenizer tokenizer) {
    return new CleaningPipeline(List.of(
        new XssSanitizeProcessor(),
        new UrlNormalizeProcessor(),
        new ImageCacheProcessor(fetcher, mediaRepo, props.mediaDirectory()),
        new MetadataExtractProcessor(tokenizer),
        new FingerprintProcessor(tokenizer)
    ));
  }

  // 五、事件观察者总线（Observer）与双采集模板管道（Template Method）

  /** 管理台 SSE 实时日志推送监听器，停机时主动关闭全部在连 {@code SseEmitter}。 */
  @Bean(destroyMethod = "close")
  SseCrawlFeedListener sseCrawlFeedListener() {
    return new SseCrawlFeedListener();
  }

  /**
   * 采集事件观察者总线：单次事件发布同步扇出至 4 个解耦监听者
   * （审计日志落库、SSE 实时流推送、读者订阅告警、Lucene NRT 索引增量同步）。
   */
  @Bean
  CrawlEventBus crawlEventBus(JobRepository jobRepo, SseCrawlFeedListener sseListener,
      ArticleRepository articleRepo, ReaderRepository readerRepo, LuceneSearchIndex luceneIndex) {
    return new CrawlEventBus(List.of(
        new AuditLogListener(jobRepo),
        sseListener,
        new SubscriptionAlertListener(articleRepo, readerRepo),
        new LuceneIndexSyncListener(articleRepo, luceneIndex)));
  }

  /** 真实校内网络增量采集模板管道。 */
  @Bean
  LiveSiteCrawlPipeline liveSiteCrawlPipeline(
      SourceRepository sourceRepo, JobRepository jobRepo, ArticleRepository articleRepo,
      SiteParserRegistry registry, CleaningPipeline cleaning, CrawlEventBus bus,
      RobotsPolicyGuard robotsGuard, HttpFetcher fetcher) {
    return new LiveSiteCrawlPipeline(
        sourceRepo, jobRepo, articleRepo, registry, cleaning, bus, robotsGuard, fetcher);
  }

  /** 离线确定性 HTML 快照回放模板管道（无需外网连通，用于演练与回归验证）。 */
  @Bean
  OfflineFixturePipeline offlineFixturePipeline(
      SourceRepository sourceRepo, JobRepository jobRepo, ArticleRepository articleRepo,
      SiteParserRegistry registry, CleaningPipeline cleaning, CrawlEventBus bus) {
    return new OfflineFixturePipeline(sourceRepo, jobRepo, articleRepo, registry, cleaning, bus);
  }

  // 六、检索分析、四格式导出策略、调度编排与冷启动预热

  @Bean
  NewsSearchService newsSearchService(ArticleRepository articleRepo, ChineseTokenizer tokenizer,
      LuceneSearchIndex luceneIndex) {
    return new NewsSearchService(articleRepo, tokenizer, luceneIndex);
  }

  @Bean
  InsightsService insightsService(ArticleRepository articleRepo, NewsSearchService searchService,
      ChineseTokenizer tokenizer) {
    return new InsightsService(articleRepo, searchService, tokenizer);
  }

  @Bean
  ArticleExportService articleExportService() {
    return new ArticleExportService();
  }

  @Bean
  ArticleExporter csvArticleExporter(ArticleExportService service) {
    return new CsvArticleExporter(service);
  }

  @Bean
  ArticleExporter jsonArticleExporter(ArticleExportService service) {
    return new JsonArticleExporter(service);
  }

  @Bean
  ArticleExporter icsArticleExporter() {
    return new IcsArticleExporter();
  }

  @Bean
  ArticleExporter rssArticleExporter() {
    return new RssArticleExporter();
  }

  /** 汇总全部 {@link ArticleExporter} 实现（csv / json / ics / rss）构建 OCP 导出策略注册表。 */
  @Bean
  ArticleExporterRegistry articleExporterRegistry(List<ArticleExporter> exporters) {
    return new ArticleExporterRegistry(exporters);
  }

  /** 爬虫并发调度编排器，停机时自动中断并回收有界工作线程池。 */
  @Bean(destroyMethod = "close")
  CrawlOrchestratorService crawlOrchestratorService(
      CQUPulseProperties props, SourceRepository sourceRepo,
      LiveSiteCrawlPipeline livePipeline, OfflineFixturePipeline offlinePipeline,
      SsrfUrlGuard ssrfGuard, RobotsPolicyGuard robotsGuard, CrawlEventBus bus) {
    return new CrawlOrchestratorService(
        props, sourceRepo, livePipeline, offlinePipeline, ssrfGuard, robotsGuard, bus);
  }

  /**
   * 冷启动空库预热引导：当开启 {@code cqupulse.bootstrap-crawl=true} 且库中尚无文章时，
   * 应用就绪后异步触发一次全源站同步。
   */
  @Bean
  ApplicationRunner bootstrapDataRunner(CQUPulseProperties props, ArticleRepository articles,
      CrawlOrchestratorService orchestrator) {
    return args -> {
      if (props.bootstrapCrawl() && articles.totalArticles() == 0) {
        orchestrator.triggerAsync("ALL", false);
      }
    };
  }
}
