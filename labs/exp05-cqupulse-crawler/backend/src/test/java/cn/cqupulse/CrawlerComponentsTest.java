package cn.cqupulse;

import static org.junit.jupiter.api.Assertions.*;

import cn.cqupulse.api.ApiException;
import cn.cqupulse.crawler.clean.CleaningContext;
import cn.cqupulse.crawler.clean.CleaningPipeline;
import cn.cqupulse.crawler.clean.FingerprintProcessor;
import cn.cqupulse.crawler.clean.MetadataExtractProcessor;
import cn.cqupulse.crawler.clean.UrlNormalizeProcessor;
import cn.cqupulse.crawler.clean.XssSanitizeProcessor;
import cn.cqupulse.crawler.event.CrawlEvent;
import cn.cqupulse.crawler.event.CrawlEventBus;
import cn.cqupulse.crawler.event.LuceneIndexSyncListener;
import cn.cqupulse.crawler.fetch.CircuitBreakerFetcher;
import cn.cqupulse.crawler.fetch.ConditionalGetFetcher;
import cn.cqupulse.crawler.fetch.FetchRequest;
import cn.cqupulse.crawler.fetch.FetchResult;
import cn.cqupulse.crawler.fetch.HttpFetcher;
import cn.cqupulse.crawler.fetch.JdkHttpFetcher;
import cn.cqupulse.crawler.fetch.RateLimitedFetcher;
import cn.cqupulse.crawler.fetch.RetryableFetcher;
import cn.cqupulse.crawler.guard.GuardResult;
import cn.cqupulse.crawler.guard.RobotsPolicyGuard;
import cn.cqupulse.crawler.guard.SsrfUrlGuard;
import cn.cqupulse.crawler.parse.CQUMainSiteParser;
import cn.cqupulse.crawler.parse.CQUNewsPortalParser;
import cn.cqupulse.crawler.parse.ParsedArticle;
import cn.cqupulse.crawler.state.CrawlJobStatus;
import cn.cqupulse.domain.CrawlSource;
import cn.cqupulse.domain.NewsArticle;
import cn.cqupulse.export.ArticleExporterRegistry;
import cn.cqupulse.export.CsvArticleExporter;
import cn.cqupulse.export.IcsArticleExporter;
import cn.cqupulse.export.JsonArticleExporter;
import cn.cqupulse.export.RssArticleExporter;
import cn.cqupulse.persistence.AdminRepository;
import cn.cqupulse.persistence.ArticleRepository;
import cn.cqupulse.persistence.Database;
import cn.cqupulse.persistence.SourceRepository;
import cn.cqupulse.search.ArticleSearchQuery;
import cn.cqupulse.search.ChineseTokenizer;
import cn.cqupulse.search.LuceneSearchIndex;
import cn.cqupulse.search.NewsSearchService;
import cn.cqupulse.service.ArticleExportService;
import cn.cqupulse.service.AuthRateLimiter;
import cn.cqupulse.service.IcsCalendarExporter;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * CQUPulse 爬虫引擎与核心领域组件单元测试套件。
 * 基于内存桩（Stub）、虚拟时钟（Clock Supplier）与 H2 内存库（{@link Database#inMemory(String)}）执行零外网依赖的确定性验证，
 * 覆盖安全合规防线、抓取装饰器链、解析与清洗管道、Lucene BM25 检索/事件总线、任务状态机与多格式导出策略。
 */
class CrawlerComponentsTest {

  // 一、安全合规守卫（SSRF、robots.txt、XSS）与任务有限状态机

  /**
   * 验证 SSRF 守卫仅放行重庆大学白名单域名及标准端口，并拦截回环、伪协议、外域、非标准端口及含 userinfo 的 URL。
   */
  @Test
  void ssrfGuardAllowsOnlyCquWebOrigins() {
    // allowLoopback=false：模拟生产策略，严禁访问本机回环服务
    SsrfUrlGuard guard = new SsrfUrlGuard(".cqu.edu.cn", false);
    assertTrue(guard.check("https://www.cqu.edu.cn/zdxw.htm").allowed());
    assertTrue(guard.check("https://news.cqu.edu.cn/archives/lecture/index.html").allowed());

    // 依次拦截 IPv4 回环、localhost、file:// 伪协议、外站域名、非 80/443 端口及含认证信息 URL（防解析混淆绕过）
    assertFalse(guard.check("http://127.0.0.1:9085/api/admin/overview").allowed());
    assertFalse(guard.check("http://localhost/secret").allowed());
    assertFalse(guard.check("file:///C:/Windows/win.ini").allowed());
    assertFalse(guard.check("https://evil.example.com/news").allowed());
    assertFalse(guard.check("https://www.cqu.edu.cn:8443/zdxw.htm").allowed());
    assertFalse(guard.check("https://user:pass@www.cqu.edu.cn/zdxw.htm").allowed());
  }

  /**
   * 验证 {@link RobotsPolicyGuard} 遵守 RFC 9309：全站禁爬返回 {@code ROBOTS_DISALLOWED}，同配路径按最长前缀 Allow 优先。
   */
  @Test
  void robotsGuardHonorsDisallowAndAllowPrecedence() {
    SsrfUrlGuard ssrf = new SsrfUrlGuard(".cqu.edu.cn", false);
    RobotsPolicyGuard robots = new RobotsPolicyGuard(HttpClient.newHttpClient(), "CQUPulse/1.0", ssrf);
    // 注入离线合成规则，避免单元测试访问真实校园网
    robots.putSyntheticPolicy("https://lib.cqu.edu.cn", "lib.cqu.edu.cn", "User-agent: *\nDisallow: /\n");
    robots.putSyntheticPolicy("https://news.cqu.edu.cn", "news.cqu.edu.cn",
        "User-agent: *\nDisallow: /private/\nAllow: /private/public-news\n");

    GuardResult blocked = robots.check("https://lib.cqu.edu.cn/index");
    assertFalse(blocked.allowed());
    assertEquals("ROBOTS_DISALLOWED", blocked.code());

    // 更长前缀 Allow (/private/public-news) 优先覆盖宽泛 Disallow (/private/)
    assertFalse(robots.check("https://news.cqu.edu.cn/private/secret.html").allowed());
    assertTrue(robots.check("https://news.cqu.edu.cn/private/public-news.html").allowed());
  }

  /**
   * 验证 {@link XssSanitizeProcessor} 剥离脚本标签、内联事件与 {@code javascript:} 协议，同时保留无害正文与白名单 HTTPS 附件链接。
   */
  @Test
  void xssSanitizerStripsScriptsAndEventHandlers() {
    String dirty = "<div onclick=\"steal()\"><script>alert(1)</script>"
        + "<p>重大新闻正文</p><a href=\"javascript:alert(2)\">坏链</a>"
        + "<a href=\"https://www.cqu.edu.cn/a.pdf\">附件</a></div>";
    String clean = XssSanitizeProcessor.sanitize(dirty, "https://www.cqu.edu.cn/");
    assertFalse(clean.contains("<script"));
    assertFalse(clean.contains("onclick"));
    assertFalse(clean.contains("javascript:"));
    assertTrue(clean.contains("重大新闻正文"));
    assertTrue(clean.contains("https://www.cqu.edu.cn/a.pdf"));
  }

  /**
   * 验证任务状态机（State，{@link CrawlJobStatus}）仅允许合法跃迁，拒绝跳级迁移及终态回退。
   */
  @Test
  void jobStateMachineRejectsIllegalTransitions() {
    assertEquals(CrawlJobStatus.RUNNING, CrawlJobStatus.QUEUED.transitionTo(CrawlJobStatus.RUNNING));
    assertEquals(CrawlJobStatus.SUCCEEDED, CrawlJobStatus.RUNNING.transitionTo(CrawlJobStatus.SUCCEEDED));
    assertThrows(IllegalStateException.class, () -> CrawlJobStatus.QUEUED.transitionTo(CrawlJobStatus.SUCCEEDED));
    assertThrows(IllegalStateException.class, () -> CrawlJobStatus.SUCCEEDED.transitionTo(CrawlJobStatus.RUNNING));
    assertThrows(IllegalStateException.class, () -> CrawlJobStatus.BLOCKED_BY_POLICY.transitionTo(CrawlJobStatus.RUNNING));
  }

  // 二、SimHash 近似去重、抓取装饰器链与解析/清洗管道

  /**
   * 验证 64 位 SimHash 的近似去重区分度：同源改写稿海明距离 {@code <= 6}，无关文章距离显著拉开（{@code > nearDist + 8}）。
   */
  @Test
  void simHashDetectsNearDuplicateAndDistinguishesUnrelated() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    String a = "11月25日，中共重庆大学第十四届委员会召开第十次全体（扩大）会议，审议通过重庆大学发展十五五规划和全会决议，持续加强人工智能学科交叉融合与拔尖创新人才自主培养。";
    String b = "11月25日，中共重庆大学第十四届委员会召开第十次全体（扩大）会议，审议通过重庆大学发展十五五规划和全会决议，加强人工智能学科交叉融合与拔尖创新人才培养。";
    String unrelated = "重庆大学图书馆开展春季古籍修复与经典阅读分享沙龙活动，欢迎虎溪校区本科生积极预约参与现场手作体验。";
    long h1 = FingerprintProcessor.computeSimHash64(tokenizer.tokenize(a));
    long h2 = FingerprintProcessor.computeSimHash64(tokenizer.tokenize(b));
    long h3 = FingerprintProcessor.computeSimHash64(tokenizer.tokenize(unrelated));
    int nearDist = FingerprintProcessor.hammingDistance(h1, h2);
    int farDist = FingerprintProcessor.hammingDistance(h1, h3);
    assertTrue(nearDist <= 6, "近似文章 SimHash 海明距离应 <= 6，实际=" + nearDist);
    assertTrue(farDist > nearDist + 8, "无关文章 SimHash 距离应显著大于近似文章");
  }

  /**
   * 验证三层抓取装饰器链（{@link RetryableFetcher} -> {@link ConditionalGetFetcher} -> {@link RateLimitedFetcher}）
   * 协同完成 503 重试、ETag/304 条件协商与最小请求节流间隔控制。
   */
  @Test
  void decoratorChainHandlesRetryRateLimitAndConditional304() {
    AtomicInteger calls = new AtomicInteger();
    // 桩抓取器按调用序号依次返回：1) 503 触发重试 -> 2) 200+ETag 建立缓存 -> 3) 断言收到缓存 ETag 并返回 304
    HttpFetcher stub = req -> {
      int n = calls.incrementAndGet();
      if (n == 1) return FetchResult.failure(503, req.url(), 5, "临时繁忙");
      if (n == 2) {
        return new FetchResult(200, req.url(), "text/html", "\"v1\"", "Thu, 26 Nov 2026 00:00:00 GMT",
            "<html>ok</html>", new byte[0], false, 10, null);
      }
      assertEquals("\"v1\"", req.etag());
      return FetchResult.notModified(req.url(), "\"v1\"", "Thu, 26 Nov 2026 00:00:00 GMT", 3);
    };

    // 域名最小间隔 40ms；3 次下游调用之间至少产生 2 段间隔（按 >= 70ms 预留调度余量）
    HttpFetcher chain = new RetryableFetcher(new ConditionalGetFetcher(new RateLimitedFetcher(stub, 40)), 2, 10);
    long t0 = System.nanoTime();
    FetchResult first = chain.fetch(FetchRequest.html("https://www.cqu.edu.cn/zdxw.htm", 40));
    assertTrue(first.isOk());
    assertEquals(2, calls.get());

    FetchResult second = chain.fetch(FetchRequest.html("https://www.cqu.edu.cn/zdxw.htm", 40));
    long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
    assertTrue(second.notModified());
    assertEquals(304, second.statusCode());
    assertTrue(elapsedMs >= 70, "限流装饰器应确保连续请求之间有等待间隔");
  }

  /**
   * 验证新闻网解析策略（{@link CQUNewsPortalParser}）精准隔离 {@code .acontent} 正文与作者，剔除导航和阅读量噪声。
   */
  @Test
  void cquNewsParserIsolatesAcontentAndExtractsAuthor() {
    String html = """
        <div class="container detail"><div class="content">
          <div class="dnav"><a href="//news.cqu.edu.cn">新闻网</a><span>正文</span></div>
          <h1 class="dtitle">重庆大学主办期刊入选ESCI数据库</h1>
          <div class="dinfo"><div class="dinfoa"><p><span>文字 : </span><a>自动化学院</a> <a>黄廷</a></p></div>
          <div class="dinfob"><span>日期 : </span><span>2026-11-25</span></div></div>
          <div class="acontent"><p>11月25日，期刊正式被ESCI数据库收录。</p></div>
          <div class="dinfo"><div class="dinfob"><span>阅读 : </span><span>102</span></div></div>
        </div></div>
        """;
    CQUNewsPortalParser parser = new CQUNewsPortalParser();
    ParsedArticle parsed = parser.parseDetail(
        "https://news.cqu.edu.cn/archives/news2/content/2026/11/25/test.html", html, null);
    assertEquals("自动化学院 黄廷", parsed.author());
    assertFalse(parsed.rawContentHtml().contains("dnav"));
    assertFalse(parsed.rawContentHtml().contains("阅读"));
    assertTrue(parsed.rawContentHtml().contains("ESCI数据库收录"));
  }

  /**
   * 验证官网解析策略（{@link CQUMainSiteParser}）优先定位 {@code #vsb_content} 并刻意保留原始 {@code <script>}，交由下游统一净化与审计对照。
   */
  @Test
  void cquMainParserPrioritizesVsbContentWhilePreservingRawScriptForCleaner() {
    String html = """
        <div class="z-detail1"><div class="hd"><h1 class="tit">测试要闻</h1><div class="info">2026.11.26 来源：宣传部</div></div>
          <div class="cont"><div id="vsb_content"><script>alert(1)</script><p>这是纯正文内容。</p></div></div>
        </div>
        """;
    CQUMainSiteParser parser = new CQUMainSiteParser();
    ParsedArticle parsed = parser.parseDetail("https://www.cqu.edu.cn/info/1101/999.htm", html, null);
    assertEquals("测试要闻", parsed.title());
    assertEquals("宣传部", parsed.author());
    // 刻意保留正文内原始脚本供 XssSanitizeProcessor 统一净化及安全审计比对，同时剥离外层壳结构
    assertTrue(parsed.rawContentHtml().contains("<script>"));
    assertFalse(parsed.rawContentHtml().contains("z-detail1"));
  }

  /**
   * 验证四阶段清洗责任链（{@link CleaningPipeline}）串联执行：XSS 净化、链接/附件规范化、活动元数据抽取与指纹分词生成。
   */
  @Test
  void cleaningPipelineRunsAllStagesAndExtractsMetadata() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    CleaningPipeline pipeline = new CleaningPipeline(List.of(
        new XssSanitizeProcessor(),
        new UrlNormalizeProcessor(),
        new MetadataExtractProcessor(tokenizer),
        new FingerprintProcessor(tokenizer)));
    CrawlSource src = new CrawlSource(1L, "cqu-main-tzgg", "通知公告", "重庆大学官网", "www.cqu.edu.cn",
        "https://www.cqu.edu.cn/tzgg.htm", "CQU_MAIN", "通知公告", true, false, 1200, 10, null, null, null, "OK", 100.0);
    ParsedArticle parsed = new ParsedArticle(
        "https://www.cqu.edu.cn/info/1631/100.htm", "关于举办人工智能竞赛的通知", "教务处",
        LocalDateTime.of(2026, 11, 26, 9, 0),
        "<script>bad()</script><p>报名截止时间：2026年12月10日 18时00分；地点：虎溪校区信息楼A101。</p><p><a href=\"/files/guide.pdf\">竞赛指南.pdf</a></p>",
        null, "", null, null, null);
    CleaningContext ctx = new CleaningContext(src, parsed, false);
    pipeline.execute(ctx);

    assertFalse(ctx.workingHtml().contains("<script"));
    assertEquals(1, ctx.attachments().size());
    assertEquals("PDF", ctx.attachments().get(0).fileExt());
    assertNotNull(ctx.eventStartAt());
    assertEquals(12, ctx.eventStartAt().getMonthValue());
    assertNotBlank(ctx.contentSha256());
    assertTrue(ctx.searchTokens().contains("人工智能"));
  }

  // 三、数据安全导出（CSV / ICS / RSS 策略注册表）、口令策略与 SSRF/条件 GET 深化

  /**
   * 验证 CSV 导出写入 UTF-8 BOM 防 Excel 乱码，并对 {@code =}/{@code +} 等前缀单元格前置单引号中和公式注入。
   */
  @Test
  void csvExporterNeutralizesSpreadsheetFormulaInjection() {
    LocalDateTime t = LocalDateTime.of(2026, 11, 27, 10, 0);
    NewsArticle dangerous = new NewsArticle(
        1L, "https://www.cqu.edu.cn/info/1/1.htm", 1L, "cqu-main-zdxw", "重大官网", "www.cqu.edu.cn", "综合新闻",
        "=CMD|' /C calc'!A0", "cmd", "+admin", t, "摘要", "<p>正文</p>", "正文", "<p>正文</p>",
        null, 1, null, null, null, null, "sha", 1L, "test", 0, 0, t, t);
    ArticleExportService exporter = new ArticleExportService();
    byte[] bytes = exporter.exportCsv(List.of(dangerous));
    // 首部 3 字节为 UTF-8 BOM（避免 Windows Excel 打开中文乱码）
    assertEquals((byte) 0xEF, bytes[0]);
    assertEquals((byte) 0xBB, bytes[1]);
    assertEquals((byte) 0xBF, bytes[2]);
    String csv = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
    // 危险前缀 '=' 与 '+' 须被单引号转义，防御电子表格 DDE/公式注入
    assertTrue(csv.contains("\"'=CMD"));
    assertTrue(csv.contains("\"'+admin\""));
  }

  /**
   * 验证强口令策略（{@link AdminRepository#validatePasswordPolicy(String, String)}）拒绝过短、纯数字、含空格、含用户名或缺少字符类的弱密码。
   */
  @Test
  void passwordPolicyEnforcesStrengthAndRejectsWeakPasswords() {
    assertThrows(IllegalArgumentException.class, () -> AdminRepository.validatePasswordPolicy("20240001", "Ab1!56"));
    assertThrows(IllegalArgumentException.class, () -> AdminRepository.validatePasswordPolicy("20240001", "12345678"));
    assertThrows(IllegalArgumentException.class, () -> AdminRepository.validatePasswordPolicy("20240001", "Abc 12345!"));
    assertThrows(IllegalArgumentException.class, () -> AdminRepository.validatePasswordPolicy("20240001", "20240001Aa!"));
    assertThrows(IllegalArgumentException.class, () -> AdminRepository.validatePasswordPolicy("tester", "abcdefgh12"));
    assertDoesNotThrow(() -> AdminRepository.validatePasswordPolicy("20240001", "CquPulse#2026"));
  }

  /**
   * 验证批量 RFC 5545 {@code .ics} 日历导出包含标准 {@code VCALENDAR} 封套、2 个 {@code VEVENT}、东八区时区与地点字段。
   */
  @Test
  void icsExporterGeneratesValidSingleAndBatchRfc5545Events() {
    LocalDateTime start = LocalDateTime.of(2026, 11, 23, 10, 30);
    NewsArticle a1 = new NewsArticle(
        99L, "https://news.cqu.edu.cn/archives/lecture/content/2026/11/23/demo1.html",
        1L, "cqu-news-lecture", "重庆大学新闻网 · 学术讲座预告", "news.cqu.edu.cn", "学术预告",
        "大连理工大学胡祥培教授学术讲座", "大连理工大学胡祥培教授学术讲座", "重大新闻网",
        start, "运筹优化与大模型智能建模", "<p>正文</p>", "正文", "<p>正文</p>",
        null, 2, "2026年11月23日 10时30分", start, "沙坪坝校区B校园经管学院101报告厅", "胡祥培 教授",
        "sha1", 1L, "运筹 优化", 0, 0, start, start);
    NewsArticle a2 = new NewsArticle(
        100L, "https://news.cqu.edu.cn/archives/lecture/content/2026/11/24/demo2.html",
        1L, "cqu-news-lecture", "重庆大学新闻网 · 学术讲座预告", "news.cqu.edu.cn", "学术预告",
        "重庆大学弘深医学论坛", "重庆大学弘深医学论坛", "重大新闻网",
        start.plusDays(1), "前沿医学研究", "<p>正文</p>", "正文", "<p>正文</p>",
        null, 2, "2026年11月24日 14时30分", start.plusDays(1), "沙坪坝校区C校园5101", "薛愿超 研究员",
        "sha2", 2L, "医学 论坛", 0, 0, start, start);

    String batch = IcsCalendarExporter.exportBatchEvents(List.of(a1, a2));
    assertTrue(batch.contains("BEGIN:VCALENDAR"));
    assertEquals(2, batch.split("BEGIN:VEVENT").length - 1);
    assertTrue(batch.contains("DTSTART;TZID=Asia/Shanghai:20261123T103000"));
    assertTrue(batch.contains("LOCATION:沙坪坝校区B校园经管学院101报告厅"));
    assertTrue(batch.contains("END:VCALENDAR"));
  }

  /**
   * 验证 SSRF 守卫拦截伪造子域、云元数据（{@code 169.254.169.254}）与 IPv6 回环，且 {@link JdkHttpFetcher} 发包前短路返回 403。
   */
  @Test
  void ssrfGuardBlocksSpoofedSubdomainsCloudMetadataAndIpv6Loopback() {
    SsrfUrlGuard guard = new SsrfUrlGuard(".cqu.edu.cn", false);
    assertFalse(guard.check("https://www.cqu.edu.cn.evil.com/zdxw.htm").allowed());
    assertFalse(guard.check("https://notcqu.edu.cn/zdxw.htm").allowed());
    assertFalse(guard.check("http://169.254.169.254/latest/meta-data/").allowed());
    assertFalse(guard.check("http://[::1]:9085/api/admin/overview").allowed());

    // JdkHttpFetcher 内置 SSRF 门禁：不发起真实网络连接，直接短路返回 403
    JdkHttpFetcher fetcher = new JdkHttpFetcher(HttpClient.newHttpClient(), guard, "CQUPulse/1.0", 2000, 65536, 262144);
    FetchResult blocked = fetcher.fetch(FetchRequest.html("http://169.254.169.254/latest/meta-data/", 100));
    assertFalse(blocked.isOk());
    assertEquals(403, blocked.statusCode());
  }

  /**
   * 验证 {@link ConditionalGetFetcher} 兼容忽略 {@code If-None-Match} 的反向代理：若 200 响应 ETag 与缓存一致则折叠为未变更并置空正文。
   */
  @Test
  void conditionalGetDetectsProxy200WithMatchingEtagAsNotModified() {
    HttpFetcher proxyStub = req -> new FetchResult(
        200, req.url(), "text/html", "\"same-etag-v9\"", "Fri, 27 Nov 2026 00:00:00 GMT",
        "<html>unchanged</html>", new byte[0], false, 8, null);
    ConditionalGetFetcher conditional = new ConditionalGetFetcher(proxyStub);
    FetchResult first = conditional.fetch(FetchRequest.html("https://www.cqu.edu.cn/kydt.htm", 100));
    assertFalse(first.notModified());
    // 上游反代虽返回 200，但 ETag 未变，折叠为 notModified 避免下游重复解析与落库
    FetchResult second = conditional.fetch(FetchRequest.html("https://www.cqu.edu.cn/kydt.htm", 100));
    assertTrue(second.notModified());
    assertEquals(200, second.statusCode());
    assertEquals("", second.bodyText());
  }

  /**
   * 验证导出策略注册表（{@link ArticleExporterRegistry}）大小写无关路由、空值默认回退 {@code csv} 及非法格式抛出 400 {@link ApiException}。
   */
  @Test
  void exporterRegistryDispatchesStrategiesAndRejectsUnsupportedFormat() {
    ArticleExportService svc = new ArticleExportService();
    ArticleExporterRegistry reg = new ArticleExporterRegistry(List.of(
        new CsvArticleExporter(svc), new JsonArticleExporter(svc),
        new IcsArticleExporter(), new RssArticleExporter()));
    assertEquals(List.of("csv", "json", "ics", "rss"), reg.supportedFormats());
    assertEquals("csv", reg.resolve("CSV").format());
    assertEquals("json", reg.resolve("json").format());
    assertEquals("ics", reg.resolve("ICS").format());
    assertEquals("rss", reg.resolve("RSS").format());
    assertEquals("csv", reg.resolve("").format());
    ApiException ex = assertThrows(ApiException.class, () -> reg.resolve("xml"));
    assertEquals(400, ex.status());
    assertEquals("UNSUPPORTED_EXPORT_FORMAT", ex.code());
  }

  /**
   * 验证 RSS 2.0 导出（{@link RssArticleExporter}）生成合法 XML 并转义 {@code & < > "} 特殊字符，防御解析破坏与脚本注入。
   */
  @Test
  void rssExporterGeneratesValidRss20XmlAndEscapesSpecialChars() {
    LocalDateTime t = LocalDateTime.of(2026, 11, 27, 14, 30);
    NewsArticle a = new NewsArticle(
        7L, "https://www.cqu.edu.cn/info/1/7.htm?a=1&b=2", 1L, "cqu-main-zdxw", "重庆大学官网", "www.cqu.edu.cn", "综合新闻",
        "AI & <安全> \"前沿\"论坛", "ai", "宣传部", t, "探讨 <script> & 大模型安全", "<p>正文</p>", "正文", "<p>正文</p>",
        null, 2, "2026年11月28日 15时00分", t.plusDays(1), "A区主教学楼", "张教授",
        "sha", 1L, "ai 安全", 0, 0, t, t);
    RssArticleExporter rss = new RssArticleExporter();
    String xml = new String(rss.export(List.of(a)), StandardCharsets.UTF_8);
    assertTrue(xml.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"));
    assertTrue(xml.contains("<rss version=\"2.0\">"));
    assertTrue(xml.contains("AI &amp; &lt;安全&gt; &quot;前沿&quot;论坛"));
    assertTrue(xml.contains("?a=1&amp;b=2"));
    assertFalse(xml.contains("<script>"));
    assertTrue(xml.contains("<category>综合新闻</category>"));
  }

  // 四、检索联想、相关性排序、事件总线隔离与查询构建者边界

  /**
   * 验证搜索联想（{@link NewsSearchService#suggest(String, int)}）覆盖空查默认推荐、中文命中 {@code <mark>} 高亮与 LIKE 通配符转义。
   */
  @Test
  void searchSuggestHandlesEmptyQueryChineseMatchAndWildcardEscape() {
    try (Database db = Database.inMemory("suggest_test_" + System.nanoTime())) {
      SourceRepository srcRepo = new SourceRepository(db);
      srcRepo.seedDefaultSources(1200);
      long srcId = srcRepo.findByCode("cqu-main-zdxw").orElseThrow().id();
      ArticleRepository artRepo = new ArticleRepository(db);
      LocalDateTime now = LocalDateTime.of(2026, 11, 27, 10, 0);
      NewsArticle draft = new NewsArticle(
          0L, "https://www.cqu.edu.cn/info/1/88.htm", srcId, "cqu-main-zdxw", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学人工智能大模型实验室发布新成果", "重庆大学人工智能大模型实验室发布新成果", "科研院",
          now, "人工智能与智能制造协同创新", "<p>人工智能</p>", "人工智能与智能制造协同创新", "<p>人工智能</p>",
          null, 2, null, null, null, null, "sha88", 88L, "重庆大学 人工智能 大模型 实验室", 0, 0, now, now);
      artRepo.saveOrMerge(draft, List.of(), null, null, now);

      NewsSearchService search = new NewsSearchService(artRepo, new ChineseTokenizer());
      NewsSearchService.SuggestResult emptyRes = search.suggest("", 5);
      assertEquals(1, emptyRes.articles().size());
      assertFalse(emptyRes.terms().isEmpty());

      NewsSearchService.SuggestResult hitRes = search.suggest("大模型", 5);
      assertEquals(1, hitRes.articles().size());
      assertTrue(hitRes.articles().get(0).highlightedTitle().contains("<mark>"));

      // SQL 通配符 %_ 须按字面量转义，防止 LIKE 注入与全表误召回
      NewsSearchService.SuggestResult wildRes = search.suggest("%_", 5);
      assertTrue(wildRes.articles().isEmpty());
    }
  }

  /**
   * 验证相关性排序（{@code sort=relevance}）将标题直接命中关键词的较早文章排在仅正文提及的更新文章之前。
   */
  @Test
  void relevanceSortRanksTitleMatchAboveNewerBodyOnlyMatch() {
    try (Database db = Database.inMemory("rel_test_" + System.nanoTime())) {
      SourceRepository srcRepo = new SourceRepository(db);
      srcRepo.seedDefaultSources(1200);
      long srcId = srcRepo.findByCode("cqu-main-kydt").orElseThrow().id();
      ArticleRepository artRepo = new ArticleRepository(db);
      LocalDateTime older = LocalDateTime.of(2026, 11, 20, 9, 0);
      LocalDateTime newer = LocalDateTime.of(2026, 11, 27, 9, 0);

      NewsArticle titleHit = new NewsArticle(
          0L, "https://www.cqu.edu.cn/info/1/t1.htm", srcId, "cqu-main-kydt", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学量子计算联合实验室揭牌", "重庆大学量子计算联合实验室揭牌", "科研院",
          older, "聚焦量子计算前沿方向", "<p>量子计算</p>", "聚焦量子计算前沿方向", "<p>量子计算</p>",
          null, 2, null, null, null, null, "sha_t1", 101L, "量子计算 实验室", 0, 0, older, older);
      NewsArticle bodyOnly = new NewsArticle(
          0L, "https://www.cqu.edu.cn/info/1/t2.htm", srcId, "cqu-main-kydt", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学召开年度科技工作总结大会", "重庆大学召开年度科技工作总结大会", "科研院",
          newer, "总结本年度各项科研进展", "<p>其中也提及量子计算方向布局。</p>", "其中也提及量子计算方向布局。", "<p>正文</p>",
          null, 2, null, null, null, null, "sha_t2", 102L, "科技 工作 量子计算", 0, 0, newer, newer);

      artRepo.saveOrMerge(titleHit, List.of(), null, null, older);
      artRepo.saveOrMerge(bodyOnly, List.of(), null, null, newer);

      NewsSearchService search = new NewsSearchService(artRepo, new ChineseTokenizer());
      NewsSearchService.SearchPage relPage = search.search(
          ArticleSearchQuery.builder().keyword("量子计算").sort("relevance").page(1).size(10).build());
      assertEquals(2, relPage.items().size());
      assertEquals("重庆大学量子计算联合实验室揭牌", relPage.items().get(0).article().title(),
          "relevance 排序应将标题命中文章排在仅正文命中的更新文章之前");
    }
  }

  /**
   * 验证事件总线（{@link CrawlEventBus}）隔离单监听器异常不阻断后续通知，以及查询构建者对非法分页参数的上下界钳位。
   */
  @Test
  void eventBusIsolatesObserverFailuresAndQueryBuilderClampsBounds() {
    AtomicInteger delivered = new AtomicInteger();
    CrawlEventBus bus = new CrawlEventBus(List.of(
        ev -> { throw new RuntimeException("simulated observer error"); },
        ev -> delivered.incrementAndGet()));
    bus.publish(CrawlEvent.of(1L, "cqu-main-zdxw", "INFO", "FETCH", "https://www.cqu.edu.cn", "test"));
    assertEquals(1, delivered.get());
    assertEquals(2, bus.listenerNames().size());

    ArticleSearchQuery q = ArticleSearchQuery.builder().page(-5).size(500).build();
    assertEquals(1, q.page());
    assertEquals(100, q.size());
  }

  // 五、Apache Lucene BM25 倒排索引、主机熔断器、防爆破限流与 SSRF 私网段

  /**
   * 验证 Lucene BM25 倒排索引（{@link LuceneSearchIndex}）标题字段加权高于正文，且同 ID {@code upsert} 幂等覆写不膨胀文档数。
   */
  @Test
  void luceneBm25InvertedIndexRanksTitleBoostAboveBodyAndSupportsUpsert() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    LocalDateTime t = LocalDateTime.of(2026, 11, 27, 10, 0);
    try (LuceneSearchIndex index = new LuceneSearchIndex(tokenizer)) {
      NewsArticle a1 = new NewsArticle(
          10L, "https://www.cqu.edu.cn/info/1/10.htm", 1L, "cqu-main-kydt", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学具身智能机器人研发取得突破", "具身智能", "科研院",
          t, "具身智能与多模态感知前沿进展", "<p>正文</p>", "具身智能机器人实验室发布新一代自主导航算法。", "<p>正文</p>",
          null, 2, null, null, null, null, "s10", 10L, "具身智能 机器人", 0, 0, t, t);
      NewsArticle a2 = new NewsArticle(
          20L, "https://www.cqu.edu.cn/info/1/20.htm", 1L, "cqu-main-kydt", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学年度科研工作交流会召开", "交流会", "科研院",
          t, "总结多学科年度科研进展", "<p>正文</p>", "会议简要回顾了材料、土木及具身智能等多个方向的合作情况。", "<p>正文</p>",
          null, 2, null, null, null, null, "s20", 20L, "科研 交流会 具身智能", 0, 0, t, t);
      index.upsert(a1);
      index.upsert(a2);
      assertEquals(2, index.indexedDocCount());

      Map<Long, Double> scores = index.searchBm25("具身智能", 10);
      assertEquals(2, scores.size());
      assertTrue(scores.get(10L) > scores.get(20L), "标题加权 BM25 得分应高于仅正文命中");

      // 同主键 ID=20 幂等覆写，索引文档总数保持 2 且新词条“研讨会”立即可检索
      NewsArticle updatedA2 = new NewsArticle(
          20L, a2.canonicalUrl(), 1L, a2.sourceCode(), a2.sourceName(), a2.host(), a2.channel(),
          "具身智能专题国际研讨会在重大开幕", "具身智能研讨会", "科研院",
          t, "具身智能国际合作专题", "<p>正文</p>", "具身智能国际合作专题研讨会。", "<p>正文</p>",
          null, 2, null, null, null, null, "s20b", 20L, "具身智能 研讨会", 0, 0, t, t);
      index.upsert(updatedA2);
      assertEquals(2, index.indexedDocCount());
      assertTrue(index.searchBm25("研讨会", 5).containsKey(20L));
    }
  }

  /**
   * 验证事件驱动的增量索引同步（{@link LuceneIndexSyncListener}）：发布 {@code ARTICLE_INSERTED} 后自动回查仓储并写入倒排索引。
   */
  @Test
  void luceneIndexSyncListenerIncrementallyUpdatesIndexOnEvent() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    try (Database db = Database.inMemory("sync_idx_" + System.nanoTime());
         LuceneSearchIndex index = new LuceneSearchIndex(tokenizer)) {
      SourceRepository srcRepo = new SourceRepository(db);
      srcRepo.seedDefaultSources(1200);
      long srcId = srcRepo.findByCode("cqu-main-zdxw").orElseThrow().id();
      ArticleRepository artRepo = new ArticleRepository(db);
      LocalDateTime now = LocalDateTime.of(2026, 11, 27, 12, 0);
      NewsArticle draft = new NewsArticle(
          0L, "https://www.cqu.edu.cn/info/1/501.htm", srcId, "cqu-main-zdxw", "重大官网", "www.cqu.edu.cn", "综合新闻",
          "重庆大学低空经济交叉学科研究院成立", "低空经济", "宣传部",
          now, "聚焦低空经济与智慧交通", "<p>低空经济</p>", "低空经济与智慧交通协同创新。", "<p>低空经济</p>",
          null, 2, null, null, null, null, "sha501", 501L, "低空经济 交叉学科", 0, 0, now, now);
      long id = artRepo.saveOrMerge(draft, List.of(), null, null, now).articleId();

      CrawlEventBus bus = new CrawlEventBus(List.of(new LuceneIndexSyncListener(artRepo, index)));
      assertEquals(0, index.indexedDocCount());
      bus.publish(CrawlEvent.of(1L, "cqu-main-zdxw", "INFO", "ARTICLE_INSERTED", String.valueOf(id), "new"));
      assertEquals(1, index.indexedDocCount());
      assertTrue(index.searchBm25("低空经济", 5).containsKey(id));
    }
  }

  /**
   * 验证主机级熔断器（{@link CircuitBreakerFetcher}）三态流转：连续失败跳闸 {@code OPEN}、冷却期短路快速失败、超时后 {@code HALF_OPEN} 试探恢复 {@code CLOSED}。
   */
  @Test
  void circuitBreakerTransitionsClosedOpenHalfOpenAndRecovers() {
    // 注入可控虚拟时钟，零等待确定性推进冷却期
    AtomicLong clock = new AtomicLong(1_000_000L);
    AtomicInteger calls = new AtomicInteger();
    HttpFetcher stub = req -> {
      int n = calls.incrementAndGet();
      if (n <= 3) return FetchResult.failure(503, req.url(), 10, "upstream 503");
      return new FetchResult(200, req.url(), "text/html", "\"v2\"", null, "<html>ok</html>",
          new byte[0], false, 5, null);
    };
    CircuitBreakerFetcher cb = new CircuitBreakerFetcher(stub, 3, 5_000L, clock::get);
    FetchRequest req = FetchRequest.html("https://news.cqu.edu.cn/archives/news2/index.html", 100);

    for (int i = 0; i < 3; i++) {
      assertFalse(cb.fetch(req).isOk());
    }
    assertEquals("OPEN", cb.snapshots().get("news.cqu.edu.cn").state());
    assertEquals(1, cb.snapshots().get("news.cqu.edu.cn").totalTrips());

    // 冷却期内短路返回 503，绝不穿透下游以防雪崩重试
    FetchResult fastFail = cb.fetch(req);
    assertFalse(fastFail.isOk());
    assertEquals(503, fastFail.statusCode());
    assertEquals(3, calls.get(), "OPEN 状态下不应调用下游抓取器");

    // 虚拟时钟推进 6000ms 越过 5000ms 冷却期，经 HALF_OPEN 试探恢复为 CLOSED
    clock.addAndGet(6_000L);
    FetchResult recovered = cb.fetch(req);
    assertTrue(recovered.isOk());
    assertEquals(4, calls.get());
    assertEquals("CLOSED", cb.snapshots().get("news.cqu.edu.cn").state());
    assertEquals(0, cb.snapshots().get("news.cqu.edu.cn").consecutiveFailures());
  }

  /**
   * 验证认证防爆破滑动窗口限流器（{@link AuthRateLimiter}）：连续失败达阈值返回 429，超窗自动解封且登录成功立即清零计数。
   */
  @Test
  void authRateLimiterBlocksBruteForceAndResetsOnSuccess() {
    AtomicLong clock = new AtomicLong(500_000L);
    AuthRateLimiter limiter = new AuthRateLimiter(4, 60_000L, clock::get);
    String key = "127.0.0.1:admin";
    for (int i = 0; i < 4; i++) {
      assertDoesNotThrow(() -> limiter.checkAllowed(key));
      limiter.recordFailure(key);
    }
    ApiException blocked = assertThrows(ApiException.class, () -> limiter.checkAllowed(key));
    assertEquals(429, blocked.status());
    assertEquals("RATE_LIMITED", blocked.code());

    // 虚拟时钟越过 60s 窗口解封，并核验登录成功后立即重置失败计数
    clock.addAndGet(61_000L);
    assertDoesNotThrow(() -> limiter.checkAllowed(key));
    limiter.recordFailure(key);
    limiter.recordSuccess(key);
    assertDoesNotThrow(() -> limiter.checkAllowed(key));
  }

  /**
   * 验证 SSRF 守卫封锁 RFC 1918 私网段（10/8、172.16/12、192.168/16）、非 HTTP 协议与非标准端口 8080。
   */
  @Test
  void ssrfGuardBlocksPrivateCidrsAndNonHttpSchemes() {
    SsrfUrlGuard guard = new SsrfUrlGuard(".cqu.edu.cn", false);
    assertFalse(guard.check("http://10.0.0.1/admin").allowed());
    assertFalse(guard.check("http://172.16.0.5/internal").allowed());
    assertFalse(guard.check("http://192.168.1.1/router").allowed());
    assertFalse(guard.check("ftp://www.cqu.edu.cn/pub/file.txt").allowed());
    assertFalse(guard.check("javascript:alert(1)").allowed());
    assertFalse(guard.check("http://www.cqu.edu.cn:8080/zdxw.htm").allowed());
  }

  /**
   * 验证熔断器人工复位（{@link CircuitBreakerFetcher#resetAll()}）无需等待冷却期即刻恢复 {@code CLOSED} 并放行流量。
   */
  @Test
  void circuitBreakerResetAllClearsOpenStateImmediately() {
    AtomicLong clock = new AtomicLong(2_000_000L);
    AtomicInteger calls = new AtomicInteger();
    HttpFetcher stub = req -> {
      if (calls.incrementAndGet() <= 2) {
        return FetchResult.failure(502, req.url(), 5, "upstream 502");
      }
      return new FetchResult(200, req.url(), "text/html", null, null, "<html>ok</html>",
          new byte[0], false, 4, null);
    };
    CircuitBreakerFetcher cb = new CircuitBreakerFetcher(stub, 2, 60_000L, clock::get);
    FetchRequest req = FetchRequest.html("https://www.cqu.edu.cn/zdxw.htm", 100);
    cb.fetch(req);
    cb.fetch(req);
    assertEquals("OPEN", cb.snapshots().get("www.cqu.edu.cn").state());

    // 手工一键复位，跳过 60s 冷却期并立即恢复正常抓取
    cb.resetAll();
    assertEquals("CLOSED", cb.snapshots().get("www.cqu.edu.cn").state());
    assertEquals(0, cb.snapshots().get("www.cqu.edu.cn").consecutiveFailures());
    assertEquals(0L, cb.snapshots().get("www.cqu.edu.cn").remainingCooldownMs());
    FetchResult res = cb.fetch(req);
    assertTrue(res.isOk());
    assertEquals("CLOSED", cb.snapshots().get("www.cqu.edu.cn").state());
  }

  /**
   * 验证 Lucene 倒排索引从持久化仓储冷启动全量重建（{@link LuceneSearchIndex#rebuildFromRepository(ArticleRepository)}）与 BM25 召回。
   */
  @Test
  void luceneIndexRebuildsAllPersistedArticlesFromRepository() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    try (Database db = Database.inMemory("rebuild_idx_" + System.nanoTime());
         LuceneSearchIndex index = new LuceneSearchIndex(tokenizer)) {
      SourceRepository srcRepo = new SourceRepository(db);
      srcRepo.seedDefaultSources(1200);
      long srcId = srcRepo.findByCode("cqu-main-kydt").orElseThrow().id();
      ArticleRepository artRepo = new ArticleRepository(db);
      LocalDateTime now = LocalDateTime.of(2026, 11, 27, 15, 0);
      artRepo.saveOrMerge(new NewsArticle(
          0L, "https://www.cqu.edu.cn/info/1/r1.htm", srcId, "cqu-main-kydt", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学高温超导磁体项目通过验收", "超导磁体", "科研院",
          now, "高温超导磁体关键技术突破", "<p>正文</p>", "高温超导磁体关键技术突破。", "<p>正文</p>",
          null, 2, null, null, null, null, "shar1", 701L, "超导 磁体", 0, 0, now, now),
          List.of(), null, null, now);
      artRepo.saveOrMerge(new NewsArticle(
          0L, "https://www.cqu.edu.cn/info/1/r2.htm", srcId, "cqu-main-kydt", "重大官网", "www.cqu.edu.cn", "科研动态",
          "重庆大学虎溪校区智慧图书馆升级开放", "智慧图书馆", "宣传部",
          now, "智慧空间与数字阅读服务全面升级", "<p>正文</p>", "智慧空间与数字阅读服务全面升级。", "<p>正文</p>",
          null, 2, null, null, null, null, "shar2", 702L, "虎溪 图书馆", 0, 0, now, now),
          List.of(), null, null, now);

      int rebuilt = index.rebuildFromRepository(artRepo);
      assertEquals(2, rebuilt);
      assertEquals(2, index.indexedDocCount());
      assertEquals(1, index.searchBm25("超导磁体", 5).size());
      assertEquals(1, index.searchBm25("智慧图书馆", 5).size());
    }
  }

  // 六、校园洞察与 Parser Drift 监控、分页重建、Retry-After 退避与生产安全护栏

  /**
   * 验证校园洞察引擎（{@link cn.cqupulse.service.InsightsService}）抽取学院排行、多校区分布，及按源统计 Parser Drift 完整度。
   */
  @Test
  void insightsServiceExtractsCquCollegesCampusesAndCompletenessMetrics() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    try (Database db = Database.inMemory("cqu_ent_" + System.nanoTime())) {
      SourceRepository srcRepo = new SourceRepository(db);
      srcRepo.seedDefaultSources(1200);
      long srcId = srcRepo.findByCode("cqu-main-zdxw").orElseThrow().id();
      ArticleRepository artRepo = new ArticleRepository(db);
      LocalDateTime now = LocalDateTime.of(2026, 11, 28, 10, 0);
      artRepo.saveOrMerge(new NewsArticle(
          0L, "https://news.cqu.edu.cn/archives/news2/content/2026/11/28/u1.html", srcId,
          "cqu-main-zdxw", "重庆大学官网·重大新闻", "news.cqu.edu.cn", "综合新闻",
          "自动化学院在虎溪校区举办具身智能研讨会", "自动化研讨会", "自动化学院 黄廷",
          now, "摘要内容", "<p>正文<img src=\"/api/media/a\"/></p>",
          "2026年11月，自动化学院在虎溪校区与A校区主教学楼联合举办学术研讨会，取得丰硕成果。", "<p>raw</p>",
          null, 2, null, null, "虎溪校区信息技术科研楼", null, "shau1", 901L, "自动化 虎溪 研讨会", 0, 0, now, now),
          List.of(), null, null, now);

      NewsSearchService search = new NewsSearchService(artRepo, tokenizer);
      cn.cqupulse.service.InsightsService insights = new cn.cqupulse.service.InsightsService(artRepo, search, tokenizer);
      Map<String, Object> analytics = insights.buildAnalytics();
      List<Map<String, Object>> colleges = (List<Map<String, Object>>) analytics.get("collegeRanking");
      assertFalse(colleges.isEmpty());
      assertEquals("自动化学院", colleges.get(0).get("name"));

      List<Map<String, Object>> campuses = (List<Map<String, Object>>) analytics.get("campusDistribution");
      assertTrue(campuses.stream().anyMatch(c -> "虎溪校区".equals(c.get("campus"))));
      assertTrue(campuses.stream().anyMatch(c -> "A校区".equals(c.get("campus"))));

      // Parser Drift 完整度雷达：作者与正文均完整提取时判定为 HEALTHY
      List<Map<String, Object>> completeness = artRepo.sourceFieldCompleteness();
      assertEquals(1, completeness.size());
      assertEquals(100, completeness.get(0).get("authorPct"));
      assertEquals(100, completeness.get(0).get("bodyPct"));
      assertEquals("HEALTHY", completeness.get(0).get("status"));
    }
  }

  /**
   * 验证海量数据可扩展性：Lucene 游标分页重建（防全表加载 OOM）以及按正文 SHA-256 / 规范化标题的索引级精确查重。
   */
  @Test
  void lucenePaginatedRebuildIndexesAcrossMultipleCursorBatchesAndExactDedupScales() {
    ChineseTokenizer tokenizer = new ChineseTokenizer();
    try (Database db = Database.inMemory("page_idx_" + System.nanoTime());
         LuceneSearchIndex index = new LuceneSearchIndex(tokenizer)) {
      SourceRepository srcRepo = new SourceRepository(db);
      srcRepo.seedDefaultSources(1200);
      long srcId = srcRepo.findByCode("cqu-main-zdxw").orElseThrow().id();
      ArticleRepository artRepo = new ArticleRepository(db);
      LocalDateTime base = LocalDateTime.of(2026, 11, 1, 8, 0);
      for (int i = 1; i <= 25; i++) {
        String title = i == 1
            ? "重庆大学深空探测联合中心发布重大成果"
            : "重庆大学校园科研与教学动态第" + i + "期";
        artRepo.saveOrMerge(new NewsArticle(
            0L, "https://www.cqu.edu.cn/info/1/p" + i + ".htm", srcId, "cqu-main-zdxw", "重大官网",
            "www.cqu.edu.cn", "综合新闻", title, title, "宣传部", base.plusHours(i),
            "摘要" + i, "<p>正文" + i + "</p>", title + " 详细正文内容说明。", "<p>raw</p>",
            null, 2, null, null, null, null, "sha_p_" + i, 1000L + i, title, 0, 0, base, base),
            List.of(), null, null, base);
      }

      // 每批 10 条强制跨 3 个游标批次重建 25 篇文档，验证分页游标不漏不重
      int totalIndexed = index.rebuildFromRepository(artRepo, 10);
      assertEquals(25, totalIndexed);
      assertEquals(25, index.indexedDocCount());
      assertEquals(1, index.searchBm25("深空探测", 5).size());

      // 精确去重路径 1：异题同文（命中正文 SHA-256 索引）
      var exactBySha = artRepo.findExactFingerprintMatch(
          "不同标题但正文指纹一致测试条目", "sha_p_1", "https://news.cqu.edu.cn/archives/other.html");
      assertTrue(exactBySha.isPresent());
      assertEquals("sha_p_1", exactBySha.get().contentSha256());

      // 精确去重路径 2：异指纹同题（命中规范化标题索引）
      var exactByTitle = artRepo.findExactFingerprintMatch(
          "重庆大学深空探测联合中心发布重大成果", "sha_new_999", "https://news.cqu.edu.cn/archives/other2.html");
      assertTrue(exactByTitle.isPresent());
    }
  }

  /**
   * 验证事件总线（{@link CrawlEventBus}）在隔离监听器故障的同时精确累加失败计数，支撑监控告警与数据对账。
   */
  @Test
  void eventBusCountsListenerFailuresAndAllowsReconciliation() {
    AtomicInteger okCount = new AtomicInteger();
    CrawlEventBus bus = new CrawlEventBus(List.of(
        ev -> { throw new IllegalStateException("downstream unavailable"); },
        ev -> okCount.incrementAndGet()));
    bus.publish(CrawlEvent.of(1L, "cqu-main-zdxw", "INFO", "ARTICLE_INSERTED", "1", "test"));
    assertEquals(1, okCount.get());
    assertEquals(1L, bus.totalListenerFailures());
    assertFalse(bus.listenerFailureCounts().isEmpty());
  }

  /**
   * 验证重试装饰器（{@link RetryableFetcher}）遵守 429 {@code Retry-After} 并将抖动退避严格封顶于 {@code maxBackoffMs}。
   */
  @Test
  void retryableFetcherHonorsRetryAfterAndClampsJitteredBackoff() {
    java.util.List<Long> sleeps = new java.util.ArrayList<>();
    AtomicInteger calls = new AtomicInteger();
    HttpFetcher stub = req -> {
      int n = calls.incrementAndGet();
      if (n == 1) {
        return FetchResult.failureWithRetryAfter(429, req.url(), 10, "rate limited", 2500L);
      }
      if (n == 2) {
        return FetchResult.failure(503, req.url(), 10, "temporary 503");
      }
      return new FetchResult(200, req.url(), "text/html", null, null, "<html>ok</html>",
          new byte[0], false, 5, null);
    };
    // 注入固定最大抖动因子 1.0 与虚拟休眠采集器，实现零真实休眠的退避封顶断言
    RetryableFetcher retry = new RetryableFetcher(stub, 3, 1000L, 2000L, () -> 1.0, sleeps::add);
    FetchResult res = retry.fetch(FetchRequest.html("https://www.cqu.edu.cn/zdxw.htm", 100));
    assertTrue(res.isOk());
    assertEquals(2L, retry.totalRetries());
    assertEquals(1L, retry.retryAfterHonored());
    assertEquals(2, sleeps.size());
    assertEquals(2000L, sleeps.get(0), "Retry-After 2500ms 应受限于 maxBackoffMs=2000ms");
    assertEquals(2000L, sleeps.get(1), "第 2 次退避叠加抖动后亦应封顶于 maxBackoffMs");
  }

  /**
   * 验证生产安全护栏（{@link cn.cqupulse.config.CQUPulseProperties#validateProductionSafety()}）：生产模式拒绝默认演示口令并 fail-fast，开发模式放行。
   */
  @Test
  void productionModeRejectsDefaultDemoPasswordAndAcceptsStrongPassword() {
    cn.cqupulse.config.CQUPulseProperties prodDefault = new cn.cqupulse.config.CQUPulseProperties(
        ".runtime/data", false, 1800000L, false, 1200L, 8000, 10000, 2,
        2097152, 4194304, "CQUPulse/1.0", ".cqu.edu.cn", true, "admin", "Demo123!");
    assertThrows(IllegalStateException.class, prodDefault::validateProductionSafety);

    cn.cqupulse.config.CQUPulseProperties prodStrong = new cn.cqupulse.config.CQUPulseProperties(
        ".runtime/data", false, 1800000L, false, 1200L, 8000, 10000, 2,
        2097152, 4194304, "CQUPulse/1.0", ".cqu.edu.cn", true, "admin", "CquPulse#2026Prod!");
    assertDoesNotThrow(prodStrong::validateProductionSafety);

    cn.cqupulse.config.CQUPulseProperties devDefault = new cn.cqupulse.config.CQUPulseProperties(
        ".runtime/data", false, 1800000L, false, 1200L, 8000, 10000, 2,
        2097152, 4194304, "CQUPulse/1.0", ".cqu.edu.cn", false, "admin", "Demo123!");
    assertDoesNotThrow(devDefault::validateProductionSafety);
  }

  /** 断言目标字符串非 {@code null} 且非纯空白。 */
  private static void assertNotBlank(String s) {
    assertNotNull(s);
    assertFalse(s.isBlank());
  }
}
