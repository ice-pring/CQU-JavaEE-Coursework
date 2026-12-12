package cn.cqupulse.api;

import cn.cqupulse.config.CQUPulseProperties;
import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.parse.SiteParser;
import cn.cqupulse.crawler.parse.SiteParserRegistry;
import cn.cqupulse.export.ArticleExporterRegistry;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.MediaRepository;
import cn.cqupulse.persistence.SourceRepository;
import cn.cqupulse.search.LuceneSearchIndex;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 系统健康检查与运行时架构自省控制器（{@code GET /api/system/**}，匿名公开）。
 * 直接读取 Spring 容器中实际装配的注册表、清洗责任链与事件总线动态反射 9 类设计模式组件与合规边界，
 * 避免静态说明与真实运行时实现脱节。
 */
@RestController
public final class SystemController {
  /** 服务启动时刻，用于实时计算 {@code uptimeSeconds}。 */
  private final Instant startedAt = Instant.now();
  private final CQUPulseProperties props;
  private final SiteParserRegistry parserRegistry;
  private final CleaningPipeline cleaningPipeline;
  private final CrawlEventBus eventBus;
  private final ArticleExporterRegistry exporterRegistry;
  private final SourceRepository sourceRepository;
  private final ArticleRepository articleRepository;
  private final MediaRepository mediaRepository;
  private final LuceneSearchIndex luceneIndex;

  public SystemController(
      CQUPulseProperties props,
      SiteParserRegistry parserRegistry,
      CleaningPipeline cleaningPipeline,
      CrawlEventBus eventBus,
      ArticleExporterRegistry exporterRegistry,
      SourceRepository sourceRepository,
      ArticleRepository articleRepository,
      MediaRepository mediaRepository,
      LuceneSearchIndex luceneIndex) {
    this.props = props;
    this.parserRegistry = parserRegistry;
    this.cleaningPipeline = cleaningPipeline;
    this.eventBus = eventBus;
    this.exporterRegistry = exporterRegistry;
    this.sourceRepository = sourceRepository;
    this.articleRepository = articleRepository;
    this.mediaRepository = mediaRepository;
    this.luceneIndex = luceneIndex;
  }

  /**
   * 服务 Liveness/Readiness 探活与存储一致性摘要：
   * 返回 H2 与 Lucene 索引滞后 {@code indexLag}、事件监听器异常数、安全模式标志及进程运行时长。
   */
  @GetMapping("/api/system/health")
  public Map<String, Object> health() {
    long totalArticles = articleRepository.totalArticles();
    int indexedDocs = luceneIndex.indexedDocCount();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", "UP");
    out.put("database", "H2_EMBEDDED_OK");
    out.put("searchEngine", "Apache Lucene 9.12 BM25 + SmartCN");
    out.put("indexedDocs", indexedDocs);
    // 衡量数据库文章总量与 Lucene 倒排索引的同步滞后，>0 时管理员可触发全量索引重建
    out.put("indexLag", Math.max(0L, totalArticles - indexedDocs));
    out.put("eventListenerFailures", eventBus.totalListenerFailures());
    out.put("productionMode", props.productionMode());
    out.put("articles", totalArticles);
    out.put("sources", sourceRepository.findAll().size());
    out.put("cachedImages", mediaRepository.countAssets());
    out.put("uptimeSeconds", Math.max(0L, Instant.now().getEpochSecond() - startedAt.getEpochSecond()));
    out.put("version", "1.0.0");
    return out;
  }

  /**
   * 运行时架构自省与安全合规透明接口：
   * 动态反射容器装配的 9 类设计模式组件、合规边界配置与实时库表/索引统计，供架构透明页消费。
   */
  @GetMapping("/api/system/architecture")
  public Map<String, Object> architecture() {
    // 动态内省容器已注册的站点解析策略编码与实现类名
    List<String> parsers = parserRegistry.all().stream()
        .map(p -> p.parserCode() + " (" + p.getClass().getSimpleName() + ")")
        .toList();

    // 9 类 GoF/企业设计模式清单：解析器、清洗阶段、事件监听器与导出格式均实时读取自运行容器
    List<Map<String, Object>> patterns = List.of(
        pattern("Strategy 策略模式", "异构站点解析策略（官网 VSB / 新闻网 CMS）", parsers),
        pattern("Factory / Registry 注册表", "解析策略与多格式导出器动态路由",
            List.of("SiteParserRegistry", "ArticleExporterRegistry")),
        pattern("Decorator 装饰器链", "HTTP 抓取分层增强（限流 → 条件 304 → 指数重试 → 主机熔断）",
            List.of("JdkHttpFetcher", "RateLimitedFetcher", "ConditionalGetFetcher", "RetryableFetcher", "CircuitBreakerFetcher")),
        pattern("Chain of Responsibility 责任链", "5 阶段正文净化、缓存与指纹流水线",
            cleaningPipeline.stageNames()),
        pattern("Template Method 模板方法", "采集主流程骨架与在线/离线回放双实现",
            List.of("AbstractCrawlPipeline", "LiveSiteCrawlPipeline", "OfflineFixturePipeline")),
        pattern("State 状态机", "采集任务生命周期受控流转（拒绝非法跳转）",
            List.of("QUEUED", "RUNNING", "SUCCEEDED / PARTIAL / BLOCKED_BY_POLICY / FAILED")),
        pattern("Observer 观察者模式", "事件总线解耦日志落库、SSE 推送、订阅雷达与 Lucene 倒排索引同步",
            eventBus.listenerNames()),
        pattern("Builder 建造者模式", "多条件复合全文检索与导出查询构建",
            List.of("ArticleSearchQuery.Builder")),
        pattern("Strategy + OCP 导出引擎", "零分支扩展多格式结构化数据导出",
            exporterRegistry.supportedFormats().stream().map(String::toUpperCase).toList())
    );

    // 汇总实时生效的安全合规边界（域名白名单、robots、逐跳 SSRF、XSS 与三层 RBAC）
    Map<String, Object> compliance = new LinkedHashMap<>();
    compliance.put("allowedHostSuffix", props.allowedHostSuffix());
    compliance.put("robotsPolicy", "RFC 9309（严格遵守 Disallow，HTTP 401/403 视同禁止抓取）");
    compliance.put("redirectProtection", "禁用自动重定向，逐跳复核 SSRF 白名单与私网 IP 封禁");
    compliance.put("xssProtection", "Jsoup Safelist 白名单净化 + CSP 响应头 + CSV 公式注入转义");
    compliance.put("accessControl", "三层 RBAC（匿名畅读 / ROLE_READER 个人空间 / ROLE_ADMIN 爬虫控制台）");

    // 汇总实时存储、跨站归并、缓存图片、Lucene 文档数与支持的导出格式
    Map<String, Object> metrics = new LinkedHashMap<>();
    metrics.put("sources", sourceRepository.findAll().size());
    metrics.put("articles", articleRepository.totalArticles());
    metrics.put("mergedDuplicates", articleRepository.totalMergedAliases());
    metrics.put("cachedImages", mediaRepository.countAssets());
    metrics.put("indexedDocs", luceneIndex.indexedDocCount());
    metrics.put("exportFormats", exporterRegistry.supportedFormats());

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("system", "CQU Pulse（重大脉动）");
    out.put("stack", "Spring Boot 3.5 + JDK 17 + Jsoup + Apache Lucene 9.12 BM25 + H2 + Vue 3");
    out.put("patternCount", patterns.size());
    out.put("patterns", patterns);
    out.put("compliance", compliance);
    out.put("metrics", metrics);
    return out;
  }

  /**
   * 构造单条保序的设计模式自省卡片字典（保持 JSON 键输出顺序稳定）。
   */
  private static Map<String, Object> pattern(String name, String role, List<String> components) {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("name", name);
    m.put("role", role);
    m.put("components", components);
    return m;
  }
}
