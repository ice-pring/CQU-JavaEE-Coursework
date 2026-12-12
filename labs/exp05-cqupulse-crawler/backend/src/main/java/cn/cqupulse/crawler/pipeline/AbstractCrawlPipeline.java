package cn.cqupulse.crawler.pipeline;

import cn.cqupulse.crawler.clean.CleaningContext;
import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.clean.FingerprintProcessor;
import cn.cqupulse.crawler.event.CrawlEvent;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.fetch.FetchResult;
import cn.cqupulse.crawler.guard.GuardResult;
import cn.cqupulse.crawler.parse.ParsedArticle;
import cn.cqupulse.crawler.parse.ParsedListItem;
import cn.cqupulse.crawler.parse.SiteParser;
import cn.cqupulse.crawler.parse.SiteParserRegistry;
import cn.cqupulse.crawler.state.CrawlJobStatus;
import cn.cqupulse.domain.CrawlJob;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.ArticleRepository.FingerprintCandidate;
import cn.cqupulse.persistence.ArticleRepository.SaveOutcome;
import cn.cqupulse.persistence.JobRepository;
import cn.cqupulse.persistence.SourceRepository;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 校内新闻采集流水线抽象基类（GoF 模板方法模式 — AbstractClass）。
 * 以 {@code final} 方法 {@link #execute} 固化“合规校验 → 列表抓取解析 → 详情清洗去重入库 → 健康度归档”骨架，
 * 串联状态机、站点解析策略与五步清洗责任链，并通过事件总线同步广播各阶段事件、解耦副作用（审计落库、SSE 推流、订阅提醒与 Lucene 索引同步）；
 * 子类（{@link LiveSiteCrawlPipeline}/{@link OfflineFixturePipeline}）仅覆写原语抓取与图片缓存钩子。
 */
public abstract class AbstractCrawlPipeline {
  /** 64 位 SimHash 跨站语义近重复海明距离阈值（仅对正文 >= 80 字生效，防短通知碰撞误合并） */
  private static final int SIMHASH_DUPLICATE_THRESHOLD = 6;

  protected final SourceRepository sourceRepository;
  protected final JobRepository jobRepository;
  protected final ArticleRepository articleRepository;
  protected final SiteParserRegistry parserRegistry;
  protected final CleaningPipeline cleaningPipeline;
  protected final CrawlEventBus eventBus;

  protected AbstractCrawlPipeline(
      SourceRepository sourceRepository,
      JobRepository jobRepository,
      ArticleRepository articleRepository,
      SiteParserRegistry parserRegistry,
      CleaningPipeline cleaningPipeline,
      CrawlEventBus eventBus) {
    this.sourceRepository = sourceRepository;
    this.jobRepository = jobRepository;
    this.articleRepository = articleRepository;
    this.parserRegistry = parserRegistry;
    this.cleaningPipeline = cleaningPipeline;
    this.eventBus = eventBus;
  }

  /**
   * 模板方法主入口（{@code final} 防止子类破坏合规与审计骨架）：推进 {@code QUEUED → RUNNING → 终态} 并完成四阶段采集归档。
   * 当 {@code ignoreHttpCache} 为 {@code true} 时忽略条件请求缓存头及已存在 URL 跳过机制，执行强制重抓。
   */
  public final CrawlJob execute(CrawlSource source, String triggerType, boolean ignoreHttpCache) {
    LocalDateTime startedAt = LocalDateTime.now();
    long startNano = System.nanoTime();
    CrawlJobStatus status = CrawlJobStatus.QUEUED;
    CrawlJob created = jobRepository.create(
        source.id(), source.code(), source.siteName() + " · " + source.name(),
        triggerType, status.name(), startedAt);
    long jobId = created.id();

    // 经状态机校验从 QUEUED 推进至 RUNNING
    status = status.transitionTo(CrawlJobStatus.RUNNING);
    jobRepository.updateStatus(jobId, status.name());
    emit(jobId, source.code(), "INFO", "PIPELINE", source.listUrl(),
        "启动采集任务 #" + jobId + "（" + triggerType + " · 策略 " + source.parserCode() + "）");

    int fetchedPages = 0;
    int skipped304 = 0;
    int newArticles = 0;
    int updatedArticles = 0;
    int mergedDuplicates = 0;
    int skippedExisting = 0;
    int failedItems = 0;
    int healthyItems = 0;
    int processedItems = 0;
    String newEtag = null;
    String newLastMod = null;
    String summary;

    try {
      // Step 1: 合规与安全守卫（SSRF 白名单 + robots.txt）
      GuardResult guard = checkCompliance(source);
      if (!guard.allowed()) {
        status = status.transitionTo(CrawlJobStatus.BLOCKED_BY_POLICY);
        String stage = guard.code().startsWith("ROBOTS") ? "ROBOTS_GUARD" : "SSRF_GUARD";
        emit(jobId, source.code(), "WARN", stage, source.listUrl(), guard.reason());
        summary = guard.reason();
        sourceRepository.recordCrawlOutcome(source.id(), null, null, LocalDateTime.now(), "BLOCKED", 100.0);
        return finishJob(created, status, startNano, fetchedPages, skipped304, newArticles,
            updatedArticles, mergedDuplicates, skippedExisting, failedItems, 100.0, summary);
      }
      emit(jobId, source.code(), "OK", "COMPLIANCE", source.listUrl(), guard.reason());

      // Step 2: 列表页抓取（支持 ETag / Last-Modified 条件请求命中 304 跳过）
      FetchResult listFetch = fetchListPage(source, ignoreHttpCache);
      if (listFetch.notModified()) {
        skipped304++;
        newEtag = listFetch.etag();
        newLastMod = listFetch.lastModified();
        status = status.transitionTo(CrawlJobStatus.SUCCEEDED);
        summary = listFetch.statusCode() == 304
            ? "列表页命中 HTTP 304 Not Modified，零正文下载完成增量校验。"
            : "列表页 ETag / Last-Modified 响应头未变更，自动短路跳过重复解析与详情抓取。";
        emit(jobId, source.code(), "HTTP", "CONDITIONAL_304", source.listUrl(), summary);
        sourceRepository.recordCrawlOutcome(source.id(), newEtag, newLastMod, LocalDateTime.now(), "OK_304", 100.0);
        return finishJob(created, status, startNano, fetchedPages, skipped304, newArticles,
            updatedArticles, mergedDuplicates, skippedExisting, failedItems, 100.0, summary);
      }
      if (!listFetch.isOk()) {
        failedItems++;
        status = status.transitionTo(CrawlJobStatus.FAILED);
        summary = "列表页抓取失败：" + listFetch.error();
        emit(jobId, source.code(), "ERROR", "FETCH_LIST", source.listUrl(), summary);
        sourceRepository.recordCrawlOutcome(source.id(), null, null, LocalDateTime.now(), "FAILED", 0.0);
        return finishJob(created, status, startNano, fetchedPages, skipped304, newArticles,
            updatedArticles, mergedDuplicates, skippedExisting, failedItems, 0.0, summary);
      }

      fetchedPages++;
      newEtag = listFetch.etag();
      newLastMod = listFetch.lastModified();
      SiteParser parser = parserRegistry.require(source.parserCode());
      List<ParsedListItem> candidates = parser.parseList(listFetch.finalUrl(), listFetch.bodyText(), source.maxItems());
      emit(jobId, source.code(), "INFO", "PARSE_LIST", source.listUrl(),
          "列表页解析完成（耗时 " + listFetch.elapsedMs() + "ms），发现 " + candidates.size() + " 条候选新闻");

      // DOM 漂移自检：列表页返回 200 却解析出 0 条链接，大概率说明源站改版，发出 DRIFT_WARN 告警提醒人工维护策略
      if (candidates.isEmpty()) {
        status = status.transitionTo(CrawlJobStatus.PARTIAL_FAILED);
        summary = "列表页解析出 0 条新闻，疑似源站 DOM 结构变更，请人工核查策略 " + parser.parserCode();
        emit(jobId, source.code(), "WARN", "DOM_DRIFT", source.listUrl(), summary);
        sourceRepository.recordCrawlOutcome(source.id(), newEtag, newLastMod, LocalDateTime.now(), "DRIFT_WARN", 20.0);
        return finishJob(created, status, startNano, fetchedPages, skipped304, newArticles,
            updatedArticles, mergedDuplicates, skippedExisting, failedItems, 20.0, summary);
      }

      // 预加载最近 400 篇文章指纹作为内存 SimHash 近重复候选窗口，避免逐篇全表扫描
      List<FingerprintCandidate> fingerprintPool = articleRepository.recentCandidates(400);

      // Step 3: 逐篇增量跳过或抓取详情 → 责任链清洗 → 跨站指纹去重 → 入库
      for (ParsedListItem item : candidates) {
        // 增量优化：常规采集中若该 URL 已作为主链接或跨站别名入库，直接跳过详情页网络请求
        if (!ignoreHttpCache && articleRepository.existsCanonicalOrAlias(item.url())) {
          skippedExisting++;
          continue;
        }
        FetchResult detailFetch = fetchDetailPage(source, item);
        if (!detailFetch.isOk()) {
          failedItems++;
          emit(jobId, source.code(), "WARN", "FETCH_DETAIL", item.url(),
              "详情页抓取失败：" + detailFetch.error());
          continue;
        }
        fetchedPages++;
        processedItems++;

        ParsedArticle parsed = parser.parseDetail(detailFetch.finalUrl(), detailFetch.bodyText(), item);
        CleaningContext ctx = new CleaningContext(source, parsed, allowImageCaching());
        cleaningPipeline.execute(ctx);

        // 健康文章判定标准：标题非空且清洗后纯文本不少于 20 字（用于评估正文选择器是否因源站改版失效）
        if (!parsed.title().isBlank() && ctx.plainText().length() >= 20) {
          healthyItems++;
        }

        // 跨站去重检测（全库精确 SHA-256/归一化标题 + 近期候选池 64 位 SimHash 海明距离 <= SIMHASH_DUPLICATE_THRESHOLD(6)）
        DuplicateMatch dup = findCrossSiteDuplicate(ctx, fingerprintPool);
        NewsArticle article = ctx.toArticle(LocalDateTime.now());
        SaveOutcome outcome = articleRepository.saveOrMerge(
            article, ctx.attachments(), dup == null ? null : dup.articleId(),
            dup == null ? null : dup.reason(), LocalDateTime.now());

        switch (outcome.action()) {
          case "INSERTED" -> {
            newArticles++;
            // 将本批次新入库文章即时追加到候选池头部，确保同一任务内前后两条重复稿也能即时互检归并
            fingerprintPool = appendCandidate(fingerprintPool,
                new FingerprintCandidate(outcome.articleId(), article.canonicalUrl(),
                    article.normalizedTitle(), article.contentSha256(), article.simhash64()));
            emit(jobId, source.code(), "OK", "PERSIST", article.canonicalUrl(),
                "入库新文：《" + shorten(article.title(), 32) + "》"
                    + (ctx.attachments().isEmpty() ? "" : " [附件×" + ctx.attachments().size() + "]")
                    + (ctx.eventTimeText() == null ? "" : " [已提取日程]"));
            // 通知订阅雷达与 Lucene 倒排索引观察者（约定 targetUrl 传递 articleId 字符串）
            emit(jobId, source.code(), "INFO", "ARTICLE_INSERTED", String.valueOf(outcome.articleId()),
                "触发关键词订阅匹配检查：文章 #" + outcome.articleId());
          }
          case "UPDATED" -> {
            updatedArticles++;
            emit(jobId, source.code(), "INFO", "PERSIST", article.canonicalUrl(),
                "正文指纹变化，已增量更新：《" + shorten(article.title(), 32) + "》");
            emit(jobId, source.code(), "INFO", "ARTICLE_UPDATED", String.valueOf(outcome.articleId()),
                "触发倒排索引增量刷新：文章 #" + outcome.articleId());
          }
          case "MERGED_DUPLICATE" -> {
            mergedDuplicates++;
            emit(jobId, source.code(), "INFO", "DEDUP_MERGE", article.canonicalUrl(),
                "跨站重复归并（" + outcome.detail() + "）：《" + shorten(article.title(), 30) + "》→ 文章 #" + outcome.articleId());
          }
          default -> skippedExisting++;
        }
      }

      // Step 4: DOM 解析健康度自检与任务终态流转（保留一位小数；无新处理项时按 100% 计）
      double healthScore = processedItems == 0 ? 100.0 : Math.round((healthyItems * 1000.0) / processedItems) / 10.0;
      // 存在单篇失败或解析健康度 < 70%（疑似局部改版）时降级为 PARTIAL_FAILED
      if (failedItems > 0 || (processedItems > 0 && healthScore < 70.0)) {
        status = status.transitionTo(CrawlJobStatus.PARTIAL_FAILED);
      } else {
        status = status.transitionTo(CrawlJobStatus.SUCCEEDED);
      }

      summary = String.format("新增 %d 篇，更新 %d 篇，跨站去重 %d 篇，已存在跳过 %d 篇，失败 %d 篇（解析健康度 %.1f%%）",
          newArticles, updatedArticles, mergedDuplicates, skippedExisting, failedItems, healthScore);
      String sourceStatus = healthScore < 70.0 ? "DRIFT_WARN" : (failedItems > 0 ? "PARTIAL" : "OK");
      sourceRepository.recordCrawlOutcome(source.id(), newEtag, newLastMod, LocalDateTime.now(), sourceStatus, healthScore);
      // 发布 COMPLETE 事件，同步触发 LuceneIndexSyncListener 批量提交尾部未落段的 IndexWriter.commit()
      emit(jobId, source.code(), "OK", "COMPLETE", source.listUrl(), summary);
      return finishJob(created, status, startNano, fetchedPages, skipped304, newArticles,
          updatedArticles, mergedDuplicates, skippedExisting, failedItems, healthScore, summary);
    } catch (Exception ex) {
      // 兜底捕获未预期异常，确保任务收敛至 FAILED 终态而非悬挂在 RUNNING
      status = status.transitionTo(CrawlJobStatus.FAILED);
      summary = "采集流水线异常：" + ex.getMessage();
      emit(jobId, source.code(), "ERROR", "PIPELINE", source.listUrl(), summary);
      sourceRepository.recordCrawlOutcome(source.id(), null, null, LocalDateTime.now(), "FAILED", 0.0);
      return finishJob(created, status, startNano, fetchedPages, skipped304, newArticles,
          updatedArticles, mergedDuplicates, skippedExisting, failedItems + 1, 0.0, summary);
    }
  }

  /** 模板原语 1：校验目标数据源是否符合安全（SSRF）与合规（robots.txt）策略。 */
  protected abstract GuardResult checkCompliance(CrawlSource source);

  /** 模板原语 2：获取数据源列表页内容（{@code ignoreHttpCache=true} 时忽略历史条件请求头）。 */
  protected abstract FetchResult fetchListPage(CrawlSource source, boolean ignoreHttpCache);

  /** 模板原语 3：获取单条候选新闻详情页 HTML。 */
  protected abstract FetchResult fetchDetailPage(CrawlSource source, ParsedListItem item);

  /** 模板钩子：控制是否允许清洗链第 3 环联网缓存图片（在线默认 {@code true}，离线子类覆写为 {@code false}）。 */
  protected boolean allowImageCaching() {
    return true;
  }

  /** 跨站重复命中结果（主文章 ID + 归并判定依据） */
  private record DuplicateMatch(long articleId, String reason) {}

  /**
   * 两级跨站查重：一级全库索引精确匹配 {@code contentSha256}/{@code normalizedTitle}（突破近期窗口限制），
   * 二级在近期 400 篇与本批次候选池中对正文 >= 80 字文章比对 64 位 SimHash 海明距离（{@code <= 6} 归并）；无重复返回 {@code null}。
   */
  private DuplicateMatch findCrossSiteDuplicate(CleaningContext ctx, List<FingerprintCandidate> pool) {
    String url = ctx.parsed().url();
    String normTitle = ctx.normalizedTitle();
    String sha = ctx.contentSha256();
    long simhash = ctx.simhash64();

    // 1. 全库索引精确查重，突破 400 篇近期候选窗口限制
    var exact = articleRepository.findExactFingerprintMatch(normTitle, sha, url);
    if (exact.isPresent()) {
      FingerprintCandidate hit = exact.get();
      if (sha.equals(hit.contentSha256())) {
        return new DuplicateMatch(hit.id(), "SHA-256 正文完全一致");
      }
      return new DuplicateMatch(hit.id(), "归一化标题完全一致");
    }

    // 2. 近期及本批次候选池内执行 SimHash 语义近重复比对
    for (FingerprintCandidate c : pool) {
      // 同 URL 属于潜在原文增量更新而非跨站重复，跳过以免自我归并
      if (c.canonicalUrl().equals(url)) continue;
      if (sha.equals(c.contentSha256())) {
        return new DuplicateMatch(c.id(), "SHA-256 正文完全一致");
      }
      if (normTitle.length() >= 10 && normTitle.equals(c.normalizedTitle())) {
        return new DuplicateMatch(c.id(), "归一化标题完全一致");
      }
      // 仅对正文 >= 80 字启用 SimHash 匹配，防超短通知特征词稀少造成误合并
      if (simhash != 0L && c.simhash64() != 0L && ctx.plainText().length() >= 80) {
        int dist = FingerprintProcessor.hammingDistance(simhash, c.simhash64());
        if (dist <= SIMHASH_DUPLICATE_THRESHOLD) {
          return new DuplicateMatch(c.id(), "SimHash 语义指纹相似 (海明距离=" + dist + ")");
        }
      }
    }
    return null;
  }

  /** 构造新列表将本批次新入库指纹前置加入候选池（不修改原列表），供同批次后续文章即时互检。 */
  private static List<FingerprintCandidate> appendCandidate(List<FingerprintCandidate> list,
      FingerprintCandidate item) {
    java.util.ArrayList<FingerprintCandidate> next = new java.util.ArrayList<>(list.size() + 1);
    next.add(item);
    next.addAll(list);
    return next;
  }

  /** 以单调时钟计算耗时并将任务终态与统计指标归档落库。 */
  private CrawlJob finishJob(CrawlJob created, CrawlJobStatus status, long startNano,
      int fetchedPages, int skipped304, int newArticles, int updatedArticles,
      int mergedDuplicates, int skippedExisting, int failedItems, double healthScore, String summary) {
    long durationMs = (System.nanoTime() - startNano) / 1_000_000L;
    CrawlJob done = new CrawlJob(
        created.id(), created.sourceId(), created.sourceCode(), created.sourceName(),
        created.triggerType(), status.name(), created.startedAt(), LocalDateTime.now(),
        durationMs, fetchedPages, skipped304, newArticles, updatedArticles,
        mergedDuplicates, skippedExisting, failedItems, healthScore, summary);
    jobRepository.complete(done);
    return done;
  }

  /** 同步发布阶段事件至 {@link CrawlEventBus}，由各观察者解耦处理副作用。 */
  protected void emit(Long jobId, String sourceCode, String level, String stage, String url, String msg) {
    eventBus.publish(CrawlEvent.of(jobId, sourceCode, level, stage, url, msg));
  }

  private static String shorten(String s, int max) {
    if (s == null) return "";
    return s.length() <= max ? s : s.substring(0, max) + "…";
  }
}
