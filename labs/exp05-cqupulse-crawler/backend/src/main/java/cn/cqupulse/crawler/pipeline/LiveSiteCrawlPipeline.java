package cn.cqupulse.crawler.pipeline;

import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.fetch.FetchRequest;
import cn.cqupulse.crawler.fetch.FetchResult;
import cn.cqupulse.crawler.fetch.HttpFetcher;
import cn.cqupulse.crawler.guard.GuardResult;
import cn.cqupulse.crawler.guard.RobotsPolicyGuard;
import cn.cqupulse.crawler.parse.ParsedListItem;
import cn.cqupulse.crawler.parse.SiteParserRegistry;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.JobRepository;
import cn.cqupulse.persistence.SourceRepository;

/**
 * 在线校内源站采集流水线（GoF 模板方法模式 — ConcreteClass）。
 * 继承 {@link AbstractCrawlPipeline} 骨架，将合规校验委托 {@link RobotsPolicyGuard}（内部串联 SSRF 校验），
 * 列表与详情抓取经五层 {@link HttpFetcher} 装饰器链透传持久化 {@code ETag}/{@code Last-Modified} 与礼貌间隔，并沿用父类开启图片缓存。
 */
public final class LiveSiteCrawlPipeline extends AbstractCrawlPipeline {
  private final RobotsPolicyGuard robotsGuard;
  private final HttpFetcher httpFetcher;

  public LiveSiteCrawlPipeline(
      SourceRepository sourceRepository,
      JobRepository jobRepository,
      ArticleRepository articleRepository,
      SiteParserRegistry parserRegistry,
      CleaningPipeline cleaningPipeline,
      CrawlEventBus eventBus,
      RobotsPolicyGuard robotsGuard,
      HttpFetcher httpFetcher) {
    super(sourceRepository, jobRepository, articleRepository, parserRegistry, cleaningPipeline, eventBus);
    this.robotsGuard = robotsGuard;
    this.httpFetcher = httpFetcher;
  }

  /** 调用 RFC 9309 + SSRF 复合守卫校验数据源列表页合规性。 */
  @Override
  protected GuardResult checkCompliance(CrawlSource source) {
    return robotsGuard.check(source.listUrl());
  }

  /** 非强制刷新时透传数据库持久化验证器以命中 304 省流。 */
  @Override
  protected FetchResult fetchListPage(CrawlSource source, boolean ignoreHttpCache) {
    String etag = ignoreHttpCache ? null : source.lastEtag();
    String lastMod = ignoreHttpCache ? null : source.lastModified();
    return httpFetcher.fetch(FetchRequest.html(source.listUrl(), etag, lastMod, source.minIntervalMs()));
  }

  /** 按数据源礼貌间隔拉取单篇详情页 HTML。 */
  @Override
  protected FetchResult fetchDetailPage(CrawlSource source, ParsedListItem item) {
    return httpFetcher.fetch(FetchRequest.html(item.url(), source.minIntervalMs()));
  }
}
