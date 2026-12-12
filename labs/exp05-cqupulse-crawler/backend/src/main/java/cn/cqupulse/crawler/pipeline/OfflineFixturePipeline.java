package cn.cqupulse.crawler.pipeline;

import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.fetch.FetchResult;
import cn.cqupulse.crawler.guard.GuardResult;
import cn.cqupulse.crawler.parse.ParsedListItem;
import cn.cqupulse.crawler.parse.SiteParserRegistry;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.JobRepository;
import cn.cqupulse.persistence.SourceRepository;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 离线快照确定性回放流水线（GoF 模板方法模式 — ConcreteClass）。
 * 与 {@link LiveSiteCrawlPipeline} 共享同一骨架、解析策略、清洗责任链与观察者分发，仅将网络请求替换为 {@code /fixtures/} 快照，
 * 并覆写 {@link #allowImageCaching()} 返回 {@code false}，保障断网演示与集成测试零外网依赖。
 */
public final class OfflineFixturePipeline extends AbstractCrawlPipeline {
  /** 离线样本路由表：校内真实 URL → 类路径 HTML 快照资源路径 */
  private static final Map<String, String> FIXTURE_MAP = Map.of(
      "https://www.cqu.edu.cn/zdxw.htm", "/fixtures/zdxw-list.html",
      "https://www.cqu.edu.cn/info/1111/70081.htm", "/fixtures/zdxw-detail-1.html",
      "https://news.cqu.edu.cn/archives/news2/index.html", "/fixtures/news2-list.html",
      "https://news.cqu.edu.cn/archives/news2/content/2026/11/25/eba3d10b3f58df8bb537d19c13d5125b012c5d73.html",
      "/fixtures/news2-detail-1.html",
      "https://news.cqu.edu.cn/archives/lecture/index.html", "/fixtures/lecture-list.html",
      "https://news.cqu.edu.cn/archives/lecture/content/2026/11/23/5748e8895723a0da63d2bc75b935735a9c0d9699.html",
      "/fixtures/lecture-detail-1.html"
  );

  public OfflineFixturePipeline(
      SourceRepository sourceRepository,
      JobRepository jobRepository,
      ArticleRepository articleRepository,
      SiteParserRegistry parserRegistry,
      CleaningPipeline cleaningPipeline,
      CrawlEventBus eventBus) {
    super(sourceRepository, jobRepository, articleRepository, parserRegistry, cleaningPipeline, eventBus);
  }

  /** 离线保留 {@code lib.cqu.edu.cn} 的 {@code ROBOTS_DISALLOWED} 阻断，便于无网验证 {@code BLOCKED_BY_POLICY} 链路。 */
  @Override
  protected GuardResult checkCompliance(CrawlSource source) {
    if ("lib.cqu.edu.cn".equalsIgnoreCase(source.host())) {
      return GuardResult.block("ROBOTS_DISALLOWED", "离线回放验证：站点 lib.cqu.edu.cn 声明 Disallow: /，已遵守协议跳过。");
    }
    return GuardResult.allow("离线快照确定性回放模式，已通过校内域名白名单校验。");
  }

  /** 离线模式忽略条件头，始终读取确定性快照。 */
  @Override
  protected FetchResult fetchListPage(CrawlSource source, boolean ignoreHttpCache) {
    return readFixture(source.listUrl());
  }

  @Override
  protected FetchResult fetchDetailPage(CrawlSource source, ParsedListItem item) {
    return readFixture(item.url());
  }

  /** 覆写模板钩子关闭联网拉图，避免离线环境触发外网超时。 */
  @Override
  protected boolean allowImageCaching() {
    return false;
  }

  /** 从类路径读取对应 URL 的离线 HTML 快照并封装为带固定验证头的 200 结果。 */
  private FetchResult readFixture(String url) {
    String path = FIXTURE_MAP.get(url);
    if (path == null) {
      return FetchResult.failure(404, url, 1, "未找到对应的离线快照样本：" + url);
    }
    try (InputStream in = getClass().getResourceAsStream(path)) {
      if (in == null) {
        return FetchResult.failure(404, url, 1, "类路径缺少快照文件：" + path);
      }
      String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
      return new FetchResult(200, url, "text/html; charset=UTF-8", "\"fixture-etag-v1\"",
          "Thu, 26 Nov 2026 08:00:00 GMT", html, new byte[0], false, 2, null);
    } catch (Exception ex) {
      return FetchResult.failure(500, url, 1, ex.getMessage());
    }
  }
}
