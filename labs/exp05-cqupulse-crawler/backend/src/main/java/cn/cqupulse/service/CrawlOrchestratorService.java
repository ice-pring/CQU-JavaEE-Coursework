package cn.cqupulse.service;

import cn.cqupulse.api.ApiException;
import cn.cqupulse.config.CQUPulseProperties;
import cn.cqupulse.crawler.clean.XssSanitizeProcessor;
import cn.cqupulse.crawler.event.CrawlEvent;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.guard.GuardResult;
import cn.cqupulse.crawler.guard.RobotsPolicyGuard;
import cn.cqupulse.crawler.guard.SsrfUrlGuard;
import cn.cqupulse.crawler.pipeline.LiveSiteCrawlPipeline;
import cn.cqupulse.crawler.pipeline.OfflineFixturePipeline;
import cn.cqupulse.domain.CrawlJob;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.persistence.SourceRepository;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 爬虫调度编排与安全合规诊断门面（GoF Facade 模式）。
 * 通过站点级原子防重锁 {@code runningSources}（并发冲突返回 409）与有界守护线程池
 * （{@code ArrayBlockingQueue} + {@code AbortPolicy}，队满即时释锁并返回 503）编排在线/离线双管道，
 * 并集成 SSRF、robots.txt 与 XSS 在线诊断及全源合规巡检。
 */
public final class CrawlOrchestratorService implements AutoCloseable {
  private static final int WORKER_THREADS = 2;
  private static final int DEFAULT_QUEUE_CAPACITY = 16;

  private final SourceRepository sourceRepository;
  private final LiveSiteCrawlPipeline livePipeline;
  private final OfflineFixturePipeline offlinePipeline;
  private final SsrfUrlGuard ssrfGuard;
  private final RobotsPolicyGuard robotsGuard;
  private final CrawlEventBus eventBus;
  /** 后台定时采集运行时开关（支持控制台热切换） */
  private final AtomicBoolean scheduleEnabled;
  private final long scheduleIntervalMs;
  private final int queueCapacity;
  /** 站点级原子防重锁：存放排队中或执行中的 sourceCode */
  private final Set<String> runningSources = ConcurrentHashMap.newKeySet();
  private final AtomicLong rejectedTasks = new AtomicLong();
  /** 有界守护线程池：固定工作线程 + 有界数组队列 + AbortPolicy 显式背压 */
  private final ThreadPoolExecutor executor;

  public CrawlOrchestratorService(
      CQUPulseProperties properties,
      SourceRepository sourceRepository,
      LiveSiteCrawlPipeline livePipeline,
      OfflineFixturePipeline offlinePipeline,
      SsrfUrlGuard ssrfGuard,
      RobotsPolicyGuard robotsGuard,
      CrawlEventBus eventBus) {
    this(properties, sourceRepository, livePipeline, offlinePipeline, ssrfGuard, robotsGuard, eventBus,
        WORKER_THREADS, DEFAULT_QUEUE_CAPACITY);
  }

  /** 支持自定义线程数与队列容量（均最小钳制为 1），供压测与单测验证队满 503 及锁释放不变量。 */
  public CrawlOrchestratorService(
      CQUPulseProperties properties,
      SourceRepository sourceRepository,
      LiveSiteCrawlPipeline livePipeline,
      OfflineFixturePipeline offlinePipeline,
      SsrfUrlGuard ssrfGuard,
      RobotsPolicyGuard robotsGuard,
      CrawlEventBus eventBus,
      int workerThreads,
      int queueCapacity) {
    this.sourceRepository = sourceRepository;
    this.livePipeline = livePipeline;
    this.offlinePipeline = offlinePipeline;
    this.ssrfGuard = ssrfGuard;
    this.robotsGuard = robotsGuard;
    this.eventBus = eventBus;
    this.scheduleEnabled = new AtomicBoolean(properties.scheduleEnabled());
    this.scheduleIntervalMs = properties.scheduleIntervalMs();
    int safeWorkers = Math.max(1, workerThreads);
    this.queueCapacity = Math.max(1, queueCapacity);
    // 显式构造有界 ThreadPoolExecutor，规避 Executors.newFixedThreadPool 隐藏的无界队列 OOM 风险
    this.executor = new ThreadPoolExecutor(
        safeWorkers, safeWorkers, 0L, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(this.queueCapacity),
        r -> {
          Thread t = new Thread(r, "cqupulse-crawl-worker");
          // 守护线程避免停机时后台采集阻塞 JVM 退出
          t.setDaemon(true);
          return t;
        },
        new ThreadPoolExecutor.AbortPolicy());
  }

  public boolean isScheduleEnabled() {
    return scheduleEnabled.get();
  }

  public long scheduleIntervalMs() {
    return scheduleIntervalMs;
  }

  /** 动态切换后台定时采集开关并向事件总线广播审计日志。 */
  public void setScheduleEnabled(boolean enabled) {
    scheduleEnabled.set(enabled);
    eventBus.publish(CrawlEvent.of(null, "SCHEDULER", "INFO", "SCHEDULE", "",
        enabled ? "已开启后台定时自动增量采集（周期 " + (scheduleIntervalMs / 60000) + " 分钟）" : "已暂停后台定时自动增量采集"));
  }

  /** 返回当前排队中或采集中源站编码的不可变快照。 */
  public Set<String> runningSourceCodes() {
    return Set.copyOf(runningSources);
  }

  /** 返回有界线程池的实时队列观测指标。 */
  public Map<String, Object> queueStats() {
    Map<String, Object> m = new LinkedHashMap<>();
    m.put("activeWorkers", executor.getActiveCount());
    m.put("maxWorkers", executor.getMaximumPoolSize());
    m.put("queuedTasks", executor.getQueue().size());
    m.put("queueCapacity", queueCapacity);
    m.put("rejectedTasks", rejectedTasks.get());
    return m;
  }

  /**
   * 非阻塞定时增量采集调度入口：仅异步投递至有界线程池，避免慢速站点阻塞 Spring 调度线程；
   * 队满时立即释放防重锁并广播 {@code QUEUE_FULL} 告警。
   */
  @Scheduled(initialDelayString = "${cqupulse.schedule-interval-ms:1800000}",
      fixedDelayString = "${cqupulse.schedule-interval-ms:1800000}")
  public void scheduledIncrementalCrawl() {
    if (!scheduleEnabled.get()) return;
    for (CrawlSource source : sourceRepository.findEnabled()) {
      // 原子占位：已在执行或排队中的站点直接跳过
      if (!runningSources.add(source.code())) continue;
      try {
        executor.submit(() -> {
          try {
            livePipeline.execute(source, "SCHEDULED", false);
          } finally {
            runningSources.remove(source.code());
          }
        });
      } catch (RejectedExecutionException ex) {
        // 关键不变量：入队失败必须立即回滚站点锁，防止该站点永久死锁无法再触发
        runningSources.remove(source.code());
        rejectedTasks.incrementAndGet();
        eventBus.publish(CrawlEvent.of(null, source.code(), "WARN", "QUEUE_FULL", source.listUrl(),
            "定时增量采集跳过「" + source.name() + "」：有界任务队列已满（容量 " + queueCapacity + "）"));
      }
    }
  }

  /**
   * 同步执行单源采集并加站点级防重锁（主要供单测或需直取 {@link CrawlJob} 结果的场景）。
   * 数据源不存在抛出 HTTP 404，同源已在采集中抛出 HTTP 409。
   */
  public CrawlJob runSingleSync(String sourceCode, String triggerType, boolean ignoreHttpCache) {
    CrawlSource source = sourceRepository.findByCode(sourceCode)
        .orElseThrow(() -> new ApiException(404, "SOURCE_NOT_FOUND", "未找到对应的数据源：" + sourceCode));
    if (!runningSources.add(source.code())) {
      throw new ApiException(409, "CRAWL_ALREADY_RUNNING",
          "数据源「" + source.name() + "」正在采集中，请等待当前任务完成。");
    }
    try {
      return livePipeline.execute(source, triggerType, ignoreHttpCache);
    } finally {
      runningSources.remove(source.code());
    }
  }

  /**
   * 异步触发单源或全部启用源站采集（{@code sourceCode} 为空或 {@code "ALL"} 表示全源）。
   * 单源在途或全部在途抛出 HTTP 409；若全部目标源因有界队列满载被拒绝则立即释锁并抛出 HTTP 503。
   */
  public Map<String, Object> triggerAsync(String sourceCode, boolean ignoreHttpCache) {
    List<CrawlSource> targets;
    if (sourceCode != null && !sourceCode.isBlank() && !"ALL".equalsIgnoreCase(sourceCode)) {
      CrawlSource single = sourceRepository.findByCode(sourceCode)
          .orElseThrow(() -> new ApiException(404, "SOURCE_NOT_FOUND", "未找到对应的数据源：" + sourceCode));
      if (!runningSources.add(single.code())) {
        throw new ApiException(409, "CRAWL_ALREADY_RUNNING",
            "数据源「" + single.name() + "」已在采集中，请勿重复并发触发。");
      }
      targets = List.of(single);
    } else {
      // 全源模式仅原子抢占当前空闲的源站，跳过已在途任务避免冲突
      List<CrawlSource> enabled = sourceRepository.findEnabled();
      targets = new ArrayList<>();
      for (CrawlSource s : enabled) {
        if (runningSources.add(s.code())) {
          targets.add(s);
        }
      }
      if (targets.isEmpty()) {
        throw new ApiException(409, "CRAWL_ALREADY_RUNNING", "全部启用数据源均在采集中，请稍候查看实时日志。");
      }
    }

    List<String> accepted = new ArrayList<>();
    List<String> rejected = new ArrayList<>();
    for (CrawlSource source : targets) {
      try {
        executor.submit(() -> {
          try {
            livePipeline.execute(source, "MANUAL", ignoreHttpCache);
          } finally {
            runningSources.remove(source.code());
          }
        });
        accepted.add(source.code());
      } catch (RejectedExecutionException ex) {
        // 队列满载被拒时务必释放已持有的站点防重锁，保证后续请求可恢复触发
        runningSources.remove(source.code());
        rejectedTasks.incrementAndGet();
        rejected.add(source.code());
      }
    }
    if (accepted.isEmpty()) {
      throw new ApiException(503, "CRAWL_QUEUE_FULL",
          "采集任务有界队列已满（容量 " + queueCapacity + "），请等待当前任务完成后再试。");
    }
    Map<String, Object> resp = new LinkedHashMap<>();
    resp.put("accepted", true);
    resp.put("sources", accepted);
    resp.put("rejectedSources", rejected);
    resp.put("ignoreHttpCache", ignoreHttpCache);
    resp.put("queue", queueStats());
    return resp;
  }

  /**
   * 按固定顺序回放 4 组内嵌 HTML 快照（官网新闻、新闻网、学术预告、图书馆合规演示源），
   * 无需外网即可确定性验证双站解析、XSS 净化、SimHash 跨站去重与 robots 合规跳过。
   */
  public List<CrawlJob> runOfflineReplay() {
    List<String> fixtureCodes = List.of("cqu-main-zdxw", "cqu-news-news2", "cqu-news-lecture", "cqu-lib-compliance");
    List<CrawlJob> jobs = new ArrayList<>();
    for (String code : fixtureCodes) {
      sourceRepository.findByCode(code).ifPresent(src -> {
        if (runningSources.add(src.code())) {
          try {
            jobs.add(offlinePipeline.execute(src, "OFFLINE_REPLAY", true));
          } finally {
            runningSources.remove(src.code());
          }
        }
      });
    }
    return jobs;
  }

  /**
   * 安全与合规边界在线诊断：按需检测目标 URL 的 SSRF / robots.txt 合规性及 HTML 的 XSS 净化效果。
   * URL 未通过 SSRF 校验时必须短路跳过 robots 探测，防止形成 SSRF 侧信道。
   */
  public Map<String, Object> diagnoseSecurity(String url, String dirtyHtml) {
    Map<String, Object> out = new LinkedHashMap<>();
    if (url != null && !url.isBlank()) {
      GuardResult ssrf = ssrfGuard.check(url);
      out.put("ssrf", ssrf);
      if (!ssrf.allowed()) {
        eventBus.publish(CrawlEvent.of(null, "SECURITY_LAB", "WARN", "SSRF_GUARD", url,
            "在线诊断触发 SSRF 防护拦截：" + ssrf.reason()));
        // SSRF 阻断后必须短路，防止通过 robots.txt 探测变相形成 SSRF 侧信道
        out.put("robots", GuardResult.block("SKIPPED_AFTER_SSRF", "已由 SSRF 白名单拦截，未向外部发起网络探测。"));
      } else {
        GuardResult robots = robotsGuard.check(url);
        out.put("robots", robots);
        if (!robots.allowed()) {
          eventBus.publish(CrawlEvent.of(null, "SECURITY_LAB", "WARN", "ROBOTS_GUARD", url,
              "在线诊断触发 robots.txt 合规跳过：" + robots.reason()));
        }
      }
    }
    if (dirtyHtml != null && !dirtyHtml.isBlank()) {
      String cleaned = XssSanitizeProcessor.sanitize(dirtyHtml, "https://www.cqu.edu.cn/");
      out.put("xssBefore", dirtyHtml);
      out.put("xssAfter", cleaned);
      out.put("xssStripped", !dirtyHtml.equals(cleaned));
    }
    return out;
  }

  /**
   * 全源站批量合规巡检：逐源核验 SSRF 白名单与 RFC 9309 robots.txt（SSRF 未放行时同样短路），
   * 完成后向事件总线发布 {@code COMPLIANCE_AUDIT} 摘要事件。
   */
  public Map<String, Object> auditAllSourcesCompliance() {
    List<CrawlSource> all = sourceRepository.findAll();
    List<Map<String, Object>> rows = new ArrayList<>();
    int allowedCount = 0;
    int blockedCount = 0;
    for (CrawlSource src : all) {
      GuardResult ssrf = ssrfGuard.check(src.listUrl());
      // SSRF 未放行时短路跳过 robots 网络拉取，严守不探测非白名单主机原则
      GuardResult robots = ssrf.allowed()
          ? robotsGuard.check(src.listUrl())
          : GuardResult.block("SKIPPED_AFTER_SSRF", "已由 SSRF 白名单拦截。");
      boolean overall = ssrf.allowed() && robots.allowed();
      if (overall) allowedCount++;
      else blockedCount++;

      Map<String, Object> row = new LinkedHashMap<>();
      row.put("code", src.code());
      row.put("name", src.name());
      row.put("siteName", src.siteName());
      row.put("host", src.host());
      row.put("listUrl", src.listUrl());
      row.put("complianceDemo", src.complianceDemo());
      row.put("ssrf", ssrf);
      row.put("robots", robots);
      row.put("overallAllowed", overall);
      rows.add(row);
    }
    eventBus.publish(CrawlEvent.of(null, "COMPLIANCE_AUDIT", "INFO", "COMPLIANCE_AUDIT", "",
        "全源合规巡检完成：共 " + all.size() + " 源，放行 " + allowedCount + " 源，合规阻断 " + blockedCount + " 源"));
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("total", all.size());
    out.put("allowed", allowedCount);
    out.put("blocked", blockedCount);
    out.put("items", rows);
    return out;
  }

  /** 容器停机时立即中断并回收后台采集线程池。 */
  @Override
  public void close() {
    executor.shutdownNow();
  }
}
