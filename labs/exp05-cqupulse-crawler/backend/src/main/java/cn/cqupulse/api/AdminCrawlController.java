package cn.cqupulse.api;

import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.event.CrawlEvent;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.event.SseCrawlFeedListener;
import cn.cqupulse.crawler.fetch.CircuitBreakerFetcher;
import cn.cqupulse.crawler.fetch.RetryableFetcher;
import cn.cqupulse.crawler.parse.SiteParserRegistry;
import cn.cqupulse.domain.CrawlJob;
import cn.cqupulse.domain.CrawlLog;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.JobRepository;
import cn.cqupulse.persistence.JobRepository.JobMetrics;
import cn.cqupulse.persistence.MediaRepository;
import cn.cqupulse.persistence.SourceRepository;
import cn.cqupulse.search.LuceneSearchIndex;
import cn.cqupulse.service.CrawlOrchestratorService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 管理员爬虫调度、实时观测、策略配置与安全边界诊断控制器（{@code /api/admin/**}）。
 * 仅允许 {@code ROLE_ADMIN} 访问且写端点均受 CSRF 保护；涵盖全景指标大盘、数据源策略配置、
 * 在线/离线采集编排、Lucene 索引重建、熔断器复位与零缓冲 SSE 实时事件流。
 */
@RestController
@RequestMapping("/api/admin")
public final class AdminCrawlController {
  /** 更新数据源策略 DTO（礼貌间隔下限 800ms、单轮 1~30 条，防高频冲击校内站点）。 */
  public record UpdateSourceRequest(boolean enabled,
                                    @Min(800) @Max(60000) long minIntervalMs,
                                    @Min(1) @Max(30) int maxItems) {}

  /** 触发在线采集请求 DTO（{@code sourceCode} 为空或 {@code "ALL"} 时调度全部启用源）。 */
  public record TriggerCrawlRequest(String sourceCode, boolean ignoreHttpCache) {}

  /** 后台定时采集调度开关 DTO。 */
  public record ScheduleToggleRequest(boolean enabled) {}

  /** 安全边界在线探针 DTO（用于校验 URL 的 SSRF/robots 规则及脏 HTML 的 XSS 净化对比）。 */
  public record DiagnoseRequest(String url, String dirtyHtml) {}

  private final SourceRepository sourceRepository;
  private final JobRepository jobRepository;
  private final ArticleRepository articleRepository;
  private final MediaRepository mediaRepository;
  private final SiteParserRegistry parserRegistry;
  private final CleaningPipeline cleaningPipeline;
  private final SseCrawlFeedListener sseFeed;
  private final CrawlOrchestratorService orchestrator;
  private final CircuitBreakerFetcher circuitBreaker;
  private final RetryableFetcher retryableFetcher;
  private final LuceneSearchIndex luceneIndex;
  private final CrawlEventBus eventBus;

  public AdminCrawlController(
      SourceRepository sourceRepository,
      JobRepository jobRepository,
      ArticleRepository articleRepository,
      MediaRepository mediaRepository,
      SiteParserRegistry parserRegistry,
      CleaningPipeline cleaningPipeline,
      SseCrawlFeedListener sseFeed,
      CrawlOrchestratorService orchestrator,
      CircuitBreakerFetcher circuitBreaker,
      RetryableFetcher retryableFetcher,
      LuceneSearchIndex luceneIndex,
      CrawlEventBus eventBus) {
    this.sourceRepository = sourceRepository;
    this.jobRepository = jobRepository;
    this.articleRepository = articleRepository;
    this.mediaRepository = mediaRepository;
    this.parserRegistry = parserRegistry;
    this.cleaningPipeline = cleaningPipeline;
    this.sseFeed = sseFeed;
    this.orchestrator = orchestrator;
    this.circuitBreaker = circuitBreaker;
    this.retryableFetcher = retryableFetcher;
    this.luceneIndex = luceneIndex;
    this.eventBus = eventBus;
  }

  /**
   * 聚合运维控制台全景指标：索引滞后、304 省流率、队列背压、重试与主机熔断快照、
   * 观察者故障计数、SSE 订阅数及 Parser Drift 字段完整度告警。
   */
  @GetMapping("/overview")
  public Map<String, Object> overview() {
    JobMetrics metrics = jobRepository.aggregateMetrics();
    // 304 省流率 = 304 命中页数 / (真实拉取页数 + 304 命中页数)，精确到 0.1%
    long totalAttempts = metrics.totalFetchedPages() + metrics.total304();
    double hit304Rate = totalAttempts == 0 ? 0.0 : Math.round(metrics.total304() * 1000.0 / totalAttempts) / 10.0;

    long totalArticles = articleRepository.totalArticles();
    int indexedDocs = luceneIndex.indexedDocCount();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("totalArticles", totalArticles);
    out.put("indexedDocs", indexedDocs);
    out.put("indexLag", Math.max(0L, totalArticles - indexedDocs));
    out.put("totalMergedDuplicates", articleRepository.totalMergedAliases());
    out.put("totalAttachments", articleRepository.totalAttachments());
    out.put("totalCachedImages", mediaRepository.countAssets());
    out.put("complianceBlocks", jobRepository.countComplianceBlocks());
    out.put("hit304Rate", hit304Rate);
    out.put("metrics", metrics);
    out.put("scheduleEnabled", orchestrator.isScheduleEnabled());
    out.put("scheduleIntervalMinutes", orchestrator.scheduleIntervalMs() / 60_000L);
    out.put("runningSources", orchestrator.runningSourceCodes());
    out.put("queueStats", orchestrator.queueStats());
    out.put("retryStats", Map.of(
        "totalRetries", retryableFetcher.totalRetries(),
        "retryAfterHonored", retryableFetcher.retryAfterHonored()));
    out.put("eventListenerFailures", eventBus.totalListenerFailures());
    out.put("listenerFailureCounts", eventBus.listenerFailureCounts());
    out.put("sseSubscribers", sseFeed.activeSubscribers());
    out.put("channelCounts", articleRepository.countByChannel());
    out.put("sourceCounts", articleRepository.countBySource());
    out.put("parsers", parserRegistry.all().stream()
        .map(p -> Map.of("code", p.parserCode(), "description", p.description())).toList());
    out.put("cleaningStages", cleaningPipeline.stageNames());
    out.put("circuitBreakers", circuitBreaker.snapshots());
    out.put("fieldCompleteness", articleRepository.sourceFieldCompleteness());
    return out;
  }

  /** 查询全部数据源配置（含内部 ETag 与限流字段，合规演示源排在末尾）。 */
  @GetMapping("/sources")
  public List<CrawlSource> sources() {
    return sourceRepository.findAll();
  }

  /**
   * 更新指定数据源的启用开关、礼貌限流间隔与单轮抓取上限（不存在返回 404）。
   */
  @PutMapping("/sources/{id}")
  public CrawlSource updateSource(@PathVariable long id, @Valid @RequestBody UpdateSourceRequest form) {
    sourceRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "SOURCE_NOT_FOUND", "未找到指定的数据源。"));
    sourceRepository.updateConfig(id, form.enabled(), form.minIntervalMs(), form.maxItems());
    return sourceRepository.findById(id).orElseThrow();
  }

  /**
   * 清空数据源保存的 {@code ETag}/{@code Last-Modified}，强制下次抓取跳过 304 拉取最新列表页（不存在返回 404）。
   */
  @PostMapping("/sources/{id}/clear-cache")
  public Map<String, Object> clearSourceCache(@PathVariable long id) {
    sourceRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "SOURCE_NOT_FOUND", "未找到指定的数据源。"));
    sourceRepository.clearHttpCache(id);
    return Map.of("cleared", true, "sourceId", id);
  }

  /**
   * 异步触发单源或全源在线采集（缺省为 {@code "ALL"}），受有界线程池与单源防重入保护。
   */
  @PostMapping("/crawl/run")
  public Map<String, Object> runCrawl(@RequestBody(required = false) TriggerCrawlRequest req) {
    String code = req == null ? "ALL" : req.sourceCode();
    boolean ignoreCache = req != null && req.ignoreHttpCache();
    return orchestrator.triggerAsync(code, ignoreCache);
  }

  /**
   * 同步执行内置离线 Fixture 回放，用于无外网环境下验证采集模板、跨站去重与清洗责任链。
   */
  @PostMapping("/crawl/offline-replay")
  public Map<String, Object> offlineReplay() {
    List<CrawlJob> jobs = orchestrator.runOfflineReplay();
    return Map.of("replayed", jobs.size(), "jobs", jobs);
  }

  /** 开启或暂停后台周期自动采集调度器。 */
  @PostMapping("/crawl/schedule")
  public Map<String, Object> toggleSchedule(@RequestBody ScheduleToggleRequest req) {
    orchestrator.setScheduleEnabled(req.enabled());
    return Map.of("scheduleEnabled", orchestrator.isScheduleEnabled());
  }

  /**
   * 安全边界在线探针：实时检验 SSRF 白名单/私网 IP、robots.txt 准入及 Jsoup XSS 净化对比
   * （仅限管理员调用，避免暴露为匿名 SSRF 探测代理）。
   */
  @PostMapping("/crawl/diagnose")
  public Map<String, Object> diagnose(@RequestBody DiagnoseRequest req) {
    return orchestrator.diagnoseSecurity(req.url(), req.dirtyHtml());
  }

  /** 对全部校内数据源执行一键 SSRF 与 RFC 9309 robots.txt 合规体检。 */
  @PostMapping("/sources/compliance-audit")
  public Map<String, Object> complianceAudit() {
    return orchestrator.auditAllSourcesCompliance();
  }

  /**
   * 基于主键游标无上限分页全量重建 Lucene BM25 倒排索引，完成后向 {@link CrawlEventBus} 发布审计与 SSE 事件。
   */
  @PostMapping("/index/rebuild")
  public Map<String, Object> rebuildLuceneIndex() {
    long t0 = System.nanoTime();
    int docs = luceneIndex.rebuildFromRepository(articleRepository);
    long elapsedMs = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
    eventBus.publish(CrawlEvent.of(null, "LUCENE_INDEX", "OK", "INDEX_REBUILD", "",
        "手工全量重建 Apache Lucene BM25 倒排索引完成：共 " + docs + " 篇，耗时 " + elapsedMs + "ms"));
    return Map.of("rebuilt", true, "indexedDocs", docs, "elapsedMs", elapsedMs);
  }

  /**
   * 手工复位全部主机熔断器为 {@code CLOSED} 健康态，目标站点维护恢复后无需等待冷却窗口。
   */
  @PostMapping("/circuit-breakers/reset")
  public Map<String, Object> resetCircuitBreakers() {
    circuitBreaker.resetAll();
    eventBus.publish(CrawlEvent.of(null, "CIRCUIT_BREAKER", "INFO", "CIRCUIT_RESET", "",
        "管理员已手动复位全部主机熔断器为 CLOSED 状态"));
    return Map.of("reset", true, "circuitBreakers", circuitBreaker.snapshots());
  }

  /** 查询近期采集任务历史（按主键倒序，{@code limit} 钳制 1~100）。 */
  @GetMapping("/crawl/jobs")
  public List<CrawlJob> jobs(@RequestParam(defaultValue = "20") int limit) {
    return jobRepository.recentJobs(Math.min(100, Math.max(1, limit)));
  }

  /** 查询单任务全生命周期时间线日志（按发生正序，{@code limit} 钳制 1~200，任务不存在返回 404）。 */
  @GetMapping("/crawl/jobs/{id}/logs")
  public List<CrawlLog> jobLogs(@PathVariable long id, @RequestParam(defaultValue = "100") int limit) {
    jobRepository.findById(id)
        .orElseThrow(() -> new ApiException(404, "JOB_NOT_FOUND", "未找到指定的采集任务。"));
    return jobRepository.logsByJobId(id, Math.min(200, Math.max(1, limit)));
  }

  /** 查询全平台近期采集与合规审计日志（倒序，支持按级别过滤，{@code limit} 钳制 1~200）。 */
  @GetMapping("/crawl/logs")
  public List<CrawlLog> logs(@RequestParam(defaultValue = "60") int limit,
      @RequestParam(defaultValue = "ALL") String level) {
    return jobRepository.recentLogs(Math.min(200, Math.max(1, limit)), level);
  }

  /**
   * 建立管理员控制台 SSE 实时采集事件流，禁用缓存与反向代理缓冲以实现低延迟推送。
   */
  @GetMapping(value = "/crawl/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public ResponseEntity<SseEmitter> events() {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        // 显式关闭 Nginx 等反向代理的响应缓冲，防止 SSE 事件滞留在代理缓冲区
        .header("X-Accel-Buffering", "no")
        .body(sseFeed.subscribe());
  }
}
