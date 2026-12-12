package cn.cqupulse;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * CQUPulse 后端 REST API 端到端（E2E）集成测试套件。
 * 启动随机端口内嵌 Servlet 容器，串联 MVC、Spring Security（会话/CSRF/三级 RBAC）、离线回放、H2、Lucene BM25 与导出引擎；
 * 通过 {@link TempDir} 与 {@link DynamicPropertySource} 隔离数据目录并关闭定时/启动爬取，保证零外网依赖的确定性验收。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CQUPulseApiIntegrationTest {

  /** 隔离临时目录，承载测试期 H2 数据库与本地媒体缓存，测试结束后由 JUnit 自动清理。 */
  @TempDir
  static Path tempDir;

  /** 重定向测试数据根目录并禁用定时调度与启动自爬，确保回放结果完全确定。 */
  @DynamicPropertySource
  static void registerProps(DynamicPropertyRegistry registry) {
    registry.add("cqupulse.data-root", () -> tempDir.toAbsolutePath().toString());
    registry.add("cqupulse.schedule-enabled", () -> "false");
    registry.add("cqupulse.bootstrap-crawl", () -> "false");
  }

  @Autowired
  TestRestTemplate rest;

  /**
   * 36 步全链路端到端业务与安全验收：依次覆盖认证/CSRF、离线回放与去重清洗、RBAC/读者工作台、检索导出、运维异常/登出、联想与 RSS/合规巡检、链路追踪及 Lucene/熔断/漂移监控。
   */
  @Test
  @SuppressWarnings("unchecked")
  void fullSecurityOfflineReplayDedupSearchAndIcsFlow() {
    // 阶段一：身份认证、会话轮换与 CSRF 双令牌安全边界（步骤 1–5）

    // 1. 未登录访问管理接口应返回 401（匿名访客仅可访问公开检索与系统自省端点）
    ResponseEntity<Map> unauth = rest.getForEntity("/api/admin/overview", Map.class);
    assertEquals(HttpStatus.UNAUTHORIZED, unauth.getStatusCode());

    // 2. 获取初始会话 Cookie 与 CSRF 令牌（用于后续写操作的防跨站请求伪造校验）
    ResponseEntity<Map> sessResp = rest.getForEntity("/api/auth/session", Map.class);
    assertEquals(HttpStatus.OK, sessResp.getStatusCode());
    String cookie = extractCookie(sessResp.getHeaders());
    String csrfHeader = String.valueOf(sessResp.getBody().get("csrfHeader"));
    String csrfToken = String.valueOf(sessResp.getBody().get("csrfToken"));

    // 3. 错误口令登录被拒绝（返回 401，不泄露账号存在性细节）
    HttpHeaders badHeaders = authHeaders(cookie, csrfHeader, csrfToken);
    ResponseEntity<Map> badLogin = rest.postForEntity("/api/auth/login",
        new HttpEntity<>(Map.of("username", "admin", "password", "wrong"), badHeaders), Map.class);
    assertEquals(HttpStatus.UNAUTHORIZED, badLogin.getStatusCode());

    // 4. 正确登录并轮换会话与 CSRF 凭据（防御会话固定攻击 Session Fixation）
    ResponseEntity<Map> loginResp = rest.postForEntity("/api/auth/login",
        new HttpEntity<>(Map.of("username", "admin", "password", "Demo123!"), badHeaders), Map.class);
    assertEquals(HttpStatus.OK, loginResp.getStatusCode());
    String adminCookie = extractCookie(loginResp.getHeaders());
    if (adminCookie == null) adminCookie = cookie;
    String adminCsrf = String.valueOf(loginResp.getBody().get("csrfToken"));

    // 5. 仅携带有效会话 Cookie 但缺少 CSRF 请求头发起管理写请求，必须被拦截返回 403
    HttpHeaders noCsrf = new HttpHeaders();
    noCsrf.setContentType(MediaType.APPLICATION_JSON);
    noCsrf.add(HttpHeaders.COOKIE, adminCookie);
    ResponseEntity<Map> csrfFail = rest.postForEntity("/api/admin/crawl/offline-replay",
        new HttpEntity<>(Map.of(), noCsrf), Map.class);
    assertEquals(HttpStatus.FORBIDDEN, csrfFail.getStatusCode());

    // 阶段二：离线快照确定性采集、合规划界、跨站去重与安全清洗验证（步骤 6–11）

    // 6. 携带有效会话与 CSRF 触发离线快照确定性回放（覆盖官网、新闻网、讲座与图书馆合规演示源）
    HttpHeaders adminHeaders = authHeaders(adminCookie, csrfHeader, adminCsrf);
    ResponseEntity<Map> replay = rest.postForEntity("/api/admin/crawl/offline-replay",
        new HttpEntity<>(Map.of(), adminHeaders), Map.class);
    assertEquals(HttpStatus.OK, replay.getStatusCode());
    List<Map<String, Object>> jobs = (List<Map<String, Object>>) replay.getBody().get("jobs");
    assertEquals(4, jobs.size());
    assertTrue(jobs.stream().anyMatch(j -> "cqu-lib-compliance".equals(j.get("sourceCode"))
        && "BLOCKED_BY_POLICY".equals(j.get("status"))), "图书馆源应命中 robots 合规阻断");
    assertTrue(jobs.stream().anyMatch(j -> "cqu-news-news2".equals(j.get("sourceCode"))
        && ((Number) j.get("mergedDuplicates")).intValue() >= 1), "双站同报文章应触发跨站去重合并");

    // 7. 公开检索接口（免登录）验证 Lucene 中文分词检索与 <mark> 摘要高亮
    ResponseEntity<Map> search = rest.getForEntity("/api/articles?q=运筹优化", Map.class);
    assertEquals(HttpStatus.OK, search.getStatusCode());
    List<Map<String, Object>> items = (List<Map<String, Object>>) search.getBody().get("items");
    assertEquals(1, items.size());
    long lectureId = ((Number) items.get(0).get("id")).longValue();
    assertTrue(String.valueOf(items.get(0).get("highlightedSummary")).contains("<mark>"));

    // 8. 验证单篇学术讲座的标准 RFC 5545 .ics 日历文件导出（含自动抽取的报告厅地点）
    ResponseEntity<String> icsResp = rest.getForEntity("/api/articles/" + lectureId + "/ics", String.class);
    assertEquals(HttpStatus.OK, icsResp.getStatusCode());
    assertTrue(icsResp.getBody().contains("BEGIN:VCALENDAR"));
    assertTrue(icsResp.getBody().contains("沙坪坝校区B校园经管学院101报告厅"));

    // 9. 验证文章详情中的 XSS 净化对照（cleanHtml 剥离脚本而 rawHtmlSample 留存审计样本）、附件提取与跨站合并来源别名
    ResponseEntity<Map> listAll = rest.getForEntity("/api/articles?q=十五五规划", Map.class);
    List<Map<String, Object>> zdxwItems = (List<Map<String, Object>>) listAll.getBody().get("items");
    assertEquals(1, zdxwItems.size());
    long zdxwId = ((Number) zdxwItems.get(0).get("id")).longValue();
    ResponseEntity<Map> detailResp = rest.getForEntity("/api/articles/" + zdxwId, Map.class);
    Map<String, Object> article = (Map<String, Object>) detailResp.getBody().get("article");
    assertFalse(String.valueOf(article.get("cleanHtml")).contains("<script"));
    assertTrue(String.valueOf(article.get("rawHtmlSample")).contains("<script"));
    assertEquals(1, ((List<?>) detailResp.getBody().get("attachments")).size());
    assertEquals(1, ((List<?>) detailResp.getBody().get("aliases")).size());

    // 10. 验证管理员在线安全诊断端点（实时测试 SSRF 回环拦截 + XSS 脏 HTML 剥离）
    ResponseEntity<Map> diag = rest.postForEntity("/api/admin/crawl/diagnose",
        new HttpEntity<>(Map.of(
            "url", "http://127.0.0.1:8085/api/admin/overview",
            "dirtyHtml", "<p onclick='x()'>安全正文</p><script>alert(1)</script>"), adminHeaders),
        Map.class);
    assertEquals(HttpStatus.OK, diag.getStatusCode());
    Map<String, Object> ssrf = (Map<String, Object>) diag.getBody().get("ssrf");
    assertEquals(Boolean.FALSE, ssrf.get("allowed"));
    assertEquals(Boolean.TRUE, diag.getBody().get("xssStripped"));
    assertFalse(String.valueOf(diag.getBody().get("xssAfter")).contains("<script"));

    // 11. 验证管理总览统计与离线回放产物一致（2 篇主文章、1 次跨站去重合并、至少 2 次合规阻断记录）
    ResponseEntity<Map> overview = rest.exchange("/api/admin/overview", HttpMethod.GET,
        new HttpEntity<>(adminHeaders), Map.class);
    assertEquals(HttpStatus.OK, overview.getStatusCode());
    assertEquals(2, ((Number) overview.getBody().get("totalArticles")).intValue());
    assertEquals(1, ((Number) overview.getBody().get("totalMergedDuplicates")).intValue());
    assertTrue(((Number) overview.getBody().get("complianceBlocks")).intValue() >= 2);

    // 阶段三：三级 RBAC 权限隔离与读者个人工作台全流程（步骤 12–13）

    // 12. 验证弱口令注册拦截（400）、强口令注册自动授予 READER 角色，以及 READER 越权访问管理接口被 403 拦截
    ResponseEntity<Map> freshSess = rest.getForEntity("/api/auth/session", Map.class);
    String rCookie = extractCookie(freshSess.getHeaders());
    String rCsrfH = String.valueOf(freshSess.getBody().get("csrfHeader"));
    String rCsrfT = String.valueOf(freshSess.getBody().get("csrfToken"));

    ResponseEntity<Map> weakReg = rest.postForEntity("/api/auth/register",
        new HttpEntity<>(Map.of("username", "20249999", "displayName", "弱口令测试", "password", "12345678"),
            authHeaders(rCookie, rCsrfH, rCsrfT)),
        Map.class);
    assertEquals(HttpStatus.BAD_REQUEST, weakReg.getStatusCode());

    ResponseEntity<Map> regResp = rest.postForEntity("/api/auth/register",
        new HttpEntity<>(Map.of("username", "20249999", "displayName", "测试同学", "password", "Reader123!"),
            authHeaders(rCookie, rCsrfH, rCsrfT)),
        Map.class);
    assertEquals(HttpStatus.OK, regResp.getStatusCode());
    assertEquals("READER", regResp.getBody().get("role"));
    String readerCookie = extractCookie(regResp.getHeaders());
    if (readerCookie == null) readerCookie = rCookie;
    HttpHeaders readerHeaders = authHeaders(readerCookie, rCsrfH, String.valueOf(regResp.getBody().get("csrfToken")));

    // 已登录普通读者访问 /api/admin/** 属于权限不足（403 Forbidden），区别于未登录的 401
    ResponseEntity<Map> forbiddenAdmin = rest.exchange("/api/admin/overview", HttpMethod.GET,
        new HttpEntity<>(readerHeaders), Map.class);
    assertEquals(HttpStatus.FORBIDDEN, forbiddenAdmin.getStatusCode());

    // 13. 验证读者关键词订阅雷达、自动回扫历史库生成提醒、文章批注笔记持久化与阅读历史埋点
    ResponseEntity<Map> subResp = rest.postForEntity("/api/reader/subscriptions",
        new HttpEntity<>(Map.of("keyword", "运筹优化", "channel", "全部"), readerHeaders), Map.class);
    assertEquals(HttpStatus.OK, subResp.getStatusCode());
    assertTrue(((Number) subResp.getBody().get("matchedCount")).intValue() >= 1);

    ResponseEntity<List> alertsResp = rest.exchange("/api/reader/alerts", HttpMethod.GET,
        new HttpEntity<>(readerHeaders), List.class);
    assertEquals(HttpStatus.OK, alertsResp.getStatusCode());
    assertFalse(alertsResp.getBody().isEmpty());

    ResponseEntity<Map> notePut = rest.exchange("/api/reader/notes/" + lectureId, HttpMethod.PUT,
        new HttpEntity<>(Map.of("content", "胡祥培教授大模型运筹建模笔记要点"), readerHeaders), Map.class);
    assertEquals(HttpStatus.OK, notePut.getStatusCode());
    ResponseEntity<Map> noteGet = rest.exchange("/api/reader/notes/" + lectureId, HttpMethod.GET,
        new HttpEntity<>(readerHeaders), Map.class);
    assertEquals("胡祥培教授大模型运筹建模笔记要点", noteGet.getBody().get("content"));

    ResponseEntity<Map> histPost = rest.postForEntity("/api/reader/history/" + lectureId,
        new HttpEntity<>(Map.of(), readerHeaders), Map.class);
    assertEquals(HttpStatus.OK, histPost.getStatusCode());

    // 阶段四：分页与查询边界、校园洞察聚合与多格式导出（步骤 14–16）

    // 14. 验证分页越界自动归位（page=999 回退至最后一页第 1 页）与按跨站热报数（sort=merged）降序排序
    ResponseEntity<Map> paged = rest.getForEntity("/api/articles?page=999&size=10&sort=merged", Map.class);
    assertEquals(HttpStatus.OK, paged.getStatusCode());
    assertEquals(1, ((Number) paged.getBody().get("page")).intValue());
    assertEquals(10, ((Number) paged.getBody().get("size")).intValue());
    List<Map<String, Object>> sortedItems = (List<Map<String, Object>>) paged.getBody().get("items");
    assertEquals(2, sortedItems.size());
    assertTrue(((Number) sortedItems.get(0).get("aliasCount")).intValue() >= 1, "merged 排序应把跨站合并文章排首位");

    // 15. 验证 SQL LIKE 通配符安全转义（URL 编码 %25_ 解码为字面量 %_，不得触发全表误匹配）
    ResponseEntity<Map> wildcardSearch = rest.getForEntity("/api/articles?q=%25_", Map.class);
    assertEquals(HttpStatus.OK, wildcardSearch.getStatusCode());
    assertEquals(0, ((Number) wildcardSearch.getBody().get("total")).intValue());

    // 16. 验证相关延伸阅读推荐、校园数据洞察聚合、批量 .ics 日历合集与 CSV/JSON 导出
    ResponseEntity<List> relatedResp = rest.getForEntity("/api/articles/" + zdxwId + "/related?limit=4", List.class);
    assertEquals(HttpStatus.OK, relatedResp.getStatusCode());

    ResponseEntity<Map> analyticsResp = rest.getForEntity("/api/articles/analytics", Map.class);
    assertEquals(HttpStatus.OK, analyticsResp.getStatusCode());
    assertEquals(2, ((Number) analyticsResp.getBody().get("totalArticles")).intValue());
    assertFalse(((List<?>) analyticsResp.getBody().get("mergedCases")).isEmpty());

    ResponseEntity<String> batchIcs = rest.getForEntity("/api/articles/events.ics", String.class);
    assertEquals(HttpStatus.OK, batchIcs.getStatusCode());
    assertTrue(batchIcs.getBody().contains("BEGIN:VCALENDAR"));

    ResponseEntity<String> csvExport = rest.getForEntity("/api/articles/export?format=csv", String.class);
    assertEquals(HttpStatus.OK, csvExport.getStatusCode());
    assertTrue(csvExport.getBody().contains("编号,频道,来源,标题"));

    ResponseEntity<Map> jsonExport = rest.getForEntity("/api/articles/export?format=json", Map.class);
    assertEquals(HttpStatus.OK, jsonExport.getStatusCode());
    assertEquals(2, ((Number) jsonExport.getBody().get("count")).intValue());

    // 阶段五：管理台日志下钻、架构自省、策略导出校验、全局异常与登出（步骤 17–22）

    // 17. 验证管理台任务明细日志下钻、RBAC 越权拦截及源配置边界校验（礼貌抓取下限 minIntervalMs 过小返回 400）
    long firstJobId = ((Number) jobs.get(0).get("id")).longValue();
    ResponseEntity<List> jobLogs = rest.exchange("/api/admin/crawl/jobs/" + firstJobId + "/logs",
        HttpMethod.GET, new HttpEntity<>(adminHeaders), List.class);
    assertEquals(HttpStatus.OK, jobLogs.getStatusCode());
    assertFalse(jobLogs.getBody().isEmpty());

    ResponseEntity<Map> readerJobLogsForbidden = rest.exchange("/api/admin/crawl/jobs/" + firstJobId + "/logs",
        HttpMethod.GET, new HttpEntity<>(readerHeaders), Map.class);
    assertEquals(HttpStatus.FORBIDDEN, readerJobLogsForbidden.getStatusCode());

    ResponseEntity<Map> badSourceCfg = rest.exchange("/api/admin/sources/1", HttpMethod.PUT,
        new HttpEntity<>(Map.of("enabled", true, "minIntervalMs", 100, "maxItems", 10), adminHeaders), Map.class);
    assertEquals(HttpStatus.BAD_REQUEST, badSourceCfg.getStatusCode());

    // 18. 验证系统架构自省端点（实时反射 Spring 容器中已装配的 9 类设计模式组件与合规边界）
    ResponseEntity<Map> archResp = rest.getForEntity("/api/system/architecture", Map.class);
    assertEquals(HttpStatus.OK, archResp.getStatusCode());
    assertEquals(9, ((Number) archResp.getBody().get("patternCount")).intValue());
    assertEquals(9, ((List<?>) archResp.getBody().get("patterns")).size());

    // 19. 验证导出策略引擎 .ics 路由及非法格式（xml）返回结构化 400 错误码
    ResponseEntity<String> icsViaStrategy = rest.getForEntity("/api/articles/export?format=ics", String.class);
    assertEquals(HttpStatus.OK, icsViaStrategy.getStatusCode());
    assertTrue(icsViaStrategy.getBody().contains("BEGIN:VCALENDAR"));

    ResponseEntity<Map> badExport = rest.getForEntity("/api/articles/export?format=xml", Map.class);
    assertEquals(HttpStatus.BAD_REQUEST, badExport.getStatusCode());
    assertEquals("UNSUPPORTED_EXPORT_FORMAT", badExport.getBody().get("code"));

    // 20. 验证读者一键清空阅读历史（核验删除条数及再次查询为空列表）
    ResponseEntity<Map> clearHist = rest.exchange("/api/reader/history", HttpMethod.DELETE,
        new HttpEntity<>(readerHeaders), Map.class);
    assertEquals(HttpStatus.OK, clearHist.getStatusCode());
    assertEquals(Boolean.TRUE, clearHist.getBody().get("cleared"));
    assertTrue(((Number) clearHist.getBody().get("deleted")).intValue() >= 1);

    ResponseEntity<List> emptyHist = rest.exchange("/api/reader/history", HttpMethod.GET,
        new HttpEntity<>(readerHeaders), List.class);
    assertEquals(HttpStatus.OK, emptyHist.getStatusCode());
    assertTrue(emptyHist.getBody().isEmpty());

    // 21. 验证全局异常处理器不将客户端错误漏成 500（路径参数类型不匹配 -> 400 / 缺失实体 -> 404）
    ResponseEntity<Map> badId = rest.getForEntity("/api/articles/not-a-number", Map.class);
    assertEquals(HttpStatus.BAD_REQUEST, badId.getStatusCode());
    assertEquals("INVALID_REQUEST", badId.getBody().get("code"));

    ResponseEntity<Map> missingArticle = rest.getForEntity("/api/articles/999999", Map.class);
    assertEquals(HttpStatus.NOT_FOUND, missingArticle.getStatusCode());
    assertEquals("ARTICLE_NOT_FOUND", missingArticle.getBody().get("code"));

    // 22. 验证登出返回标准 200 JSON 并立即在服务端销毁会话，旧 Cookie 访问受保护读者接口返回 401
    ResponseEntity<Map> logoutResp = rest.postForEntity("/api/auth/logout",
        new HttpEntity<>(Map.of(), readerHeaders), Map.class);
    assertEquals(HttpStatus.OK, logoutResp.getStatusCode());
    assertEquals(Boolean.TRUE, logoutResp.getBody().get("loggedOut"));

    ResponseEntity<Map> afterLogout = rest.exchange("/api/reader/summary", HttpMethod.GET,
        new HttpEntity<>(readerHeaders), Map.class);
    assertEquals(HttpStatus.UNAUTHORIZED, afterLogout.getStatusCode());

    // 阶段六：实时搜索联想、RSS 2.0 订阅扩展与全源批量合规巡检（步骤 23–26）

    // 23. 实时搜索联想：空关键词返回最新默认建议，中文关键词精准命中
    ResponseEntity<Map> sugDefault = rest.getForEntity("/api/articles/suggest?q=&limit=5", Map.class);
    assertEquals(HttpStatus.OK, sugDefault.getStatusCode());
    assertEquals(2, ((List<?>) sugDefault.getBody().get("articles")).size());

    ResponseEntity<Map> sugHit = rest.getForEntity("/api/articles/suggest?q=运筹优化&limit=5", Map.class);
    assertEquals(HttpStatus.OK, sugHit.getStatusCode());
    List<Map<String, Object>> sugArts = (List<Map<String, Object>>) sugHit.getBody().get("articles");
    assertEquals(1, sugArts.size());

    // 24. 验证标准 RSS 2.0 订阅源及 Strategy 导出引擎 format=rss 路由
    ResponseEntity<String> rssFeed = rest.getForEntity("/api/articles/rss.xml", String.class);
    assertEquals(HttpStatus.OK, rssFeed.getStatusCode());
    assertTrue(rssFeed.getBody().contains("<rss version=\"2.0\">"));
    assertTrue(rssFeed.getBody().contains("<item>"));

    ResponseEntity<String> rssExport = rest.getForEntity("/api/articles/export?format=rss", String.class);
    assertEquals(HttpStatus.OK, rssExport.getStatusCode());
    assertTrue(rssExport.getBody().contains("<rss version=\"2.0\">"));

    // 25. 验证系统架构自省自动反射 4 种导出格式（验证策略注册表遵循开闭原则 OCP）
    ResponseEntity<Map> archNow = rest.getForEntity("/api/system/architecture", Map.class);
    Map<String, Object> archMetrics = (Map<String, Object>) archNow.getBody().get("metrics");
    assertEquals(List.of("csv", "json", "ics", "rss"), archMetrics.get("exportFormats"));

    // 26. 验证全源批量合规巡检接口仅限 ADMIN 访问且返回全量 9 源矩阵（已登出旧读者凭据发起 POST 触发 403 CSRF 拦截）
    ResponseEntity<Map> auditUnauth = rest.postForEntity("/api/admin/sources/compliance-audit",
        new HttpEntity<>(Map.of(), readerHeaders), Map.class);
    assertEquals(HttpStatus.FORBIDDEN, auditUnauth.getStatusCode());

    ResponseEntity<Map> auditAdmin = rest.postForEntity("/api/admin/sources/compliance-audit",
        new HttpEntity<>(Map.of(), adminHeaders), Map.class);
    assertEquals(HttpStatus.OK, auditAdmin.getStatusCode());
    assertEquals(9, ((Number) auditAdmin.getBody().get("total")).intValue());
    assertEquals(9, ((List<?>) auditAdmin.getBody().get("items")).size());

    // 阶段七：系统健康探针与企业级请求链路追踪（步骤 27–28）

    // 27. 验证系统健康探针端点及响应拦截器注入的链路追踪与耗时观测头（X-Request-Id / X-Response-Time-Ms）
    ResponseEntity<Map> health = rest.getForEntity("/api/system/health", Map.class);
    assertEquals(HttpStatus.OK, health.getStatusCode());
    assertEquals("UP", health.getBody().get("status"));
    assertEquals(2, ((Number) health.getBody().get("articles")).intValue());
    assertEquals(9, ((Number) health.getBody().get("sources")).intValue());
    assertNotNull(health.getHeaders().getFirst("X-Request-Id"));
    assertFalse(health.getHeaders().getFirst("X-Request-Id").isBlank());
    String latencyHeader = health.getHeaders().getFirst("X-Response-Time-Ms");
    assertNotNull(latencyHeader, "REST 响应应携带 X-Response-Time-Ms 耗时观测头");
    assertTrue(Long.parseLong(latencyHeader) >= 0);

    // 28. 验证客户端自定义 X-Request-Id 透传，以及错误响应体 traceId 与响应头严格一致（便于日志排障）
    HttpHeaders traceHdrs = new HttpHeaders();
    traceHdrs.set("X-Request-Id", "cqu-trace-2026");
    ResponseEntity<Map> traced404 = rest.exchange("/api/articles/999998", HttpMethod.GET,
        new HttpEntity<>(traceHdrs), Map.class);
    assertEquals(HttpStatus.NOT_FOUND, traced404.getStatusCode());
    assertEquals("cqu-trace-2026", traced404.getHeaders().getFirst("X-Request-Id"));
    assertEquals("cqu-trace-2026", traced404.getBody().get("traceId"));

    // 阶段八：Lucene BM25 索引同步/重建、熔断复位、校园洞察与 Parser Drift 运维闭环（步骤 29–36）

    // 29. 验证 Lucene BM25 倒排索引由事件总线自动同步，并按 relevance 返回正相关得分 relevanceScore
    ResponseEntity<Map> bm25Resp = rest.getForEntity("/api/articles?q=运筹优化&sort=relevance", Map.class);
    assertEquals(HttpStatus.OK, bm25Resp.getStatusCode());
    List<Map<String, Object>> bm25Items = (List<Map<String, Object>>) bm25Resp.getBody().get("items");
    assertEquals(1, bm25Items.size());
    assertNotNull(bm25Items.get(0).get("relevanceScore"), "Lucene BM25 检索结果应返回 relevanceScore");
    assertTrue(((Number) bm25Items.get(0).get("relevanceScore")).doubleValue() > 0.0);

    // 30. 验证健康探针实时暴露 Lucene 倒排索引引擎标识与当前已索引文档数
    assertTrue(String.valueOf(health.getBody().get("searchEngine")).contains("Lucene"));
    assertEquals(2, ((Number) health.getBody().get("indexedDocs")).intValue());

    // 31. 验证系统架构自省清单包含韧性装饰器（CircuitBreakerFetcher）与索引同步监听器（LuceneIndexSyncListener）
    String archJson = String.valueOf(archNow.getBody());
    assertTrue(archJson.contains("CircuitBreakerFetcher"));
    assertTrue(archJson.contains("LuceneIndexSyncListener"));

    // 32. 管理台 Lucene 全量索引重建：拦截失效读者凭据，核验重建文档数与耗时统计
    ResponseEntity<Map> rebuildForbidden = rest.postForEntity("/api/admin/index/rebuild",
        new HttpEntity<>(Map.of(), readerHeaders), Map.class);
    assertEquals(HttpStatus.FORBIDDEN, rebuildForbidden.getStatusCode());

    ResponseEntity<Map> rebuildOk = rest.postForEntity("/api/admin/index/rebuild",
        new HttpEntity<>(Map.of(), adminHeaders), Map.class);
    assertEquals(HttpStatus.OK, rebuildOk.getStatusCode());
    assertEquals(Boolean.TRUE, rebuildOk.getBody().get("rebuilt"));
    assertEquals(2, ((Number) rebuildOk.getBody().get("indexedDocs")).intValue());
    assertTrue(((Number) rebuildOk.getBody().get("elapsedMs")).longValue() >= 1L);

    // 33. 验证管理台主机级熔断器一键手工复位端点
    ResponseEntity<Map> cbReset = rest.postForEntity("/api/admin/circuit-breakers/reset",
        new HttpEntity<>(Map.of(), adminHeaders), Map.class);
    assertEquals(HttpStatus.OK, cbReset.getStatusCode());
    assertEquals(Boolean.TRUE, cbReset.getBody().get("reset"));
    assertNotNull(cbReset.getBody().get("circuitBreakers"));

    // 34. 验证校园数据洞察增强字段：学院活跃榜、多校区分布与跨站去重案例的 0x 十六进制 SimHash 指纹
    ResponseEntity<Map> enrichedAnalytics = rest.getForEntity("/api/articles/analytics", Map.class);
    assertEquals(HttpStatus.OK, enrichedAnalytics.getStatusCode());
    assertNotNull(enrichedAnalytics.getBody().get("collegeRanking"));
    assertNotNull(enrichedAnalytics.getBody().get("campusDistribution"));
    List<Map<String, Object>> mergedList = (List<Map<String, Object>>) enrichedAnalytics.getBody().get("mergedCases");
    assertFalse(mergedList.isEmpty());
    assertTrue(String.valueOf(mergedList.get(0).get("simhashHex")).startsWith("0x"));

    // 35. 验证管理台概览返回字段级解析完整度雷达（Parser Drift 监控）、索引零延迟（indexLag=0）、事件零失败及有界线程池队列容量（16）
    ResponseEntity<Map> ovNow = rest.exchange("/api/admin/overview", HttpMethod.GET,
        new HttpEntity<>(adminHeaders), Map.class);
    assertEquals(HttpStatus.OK, ovNow.getStatusCode());
    List<?> completeness = (List<?>) ovNow.getBody().get("fieldCompleteness");
    assertNotNull(completeness);
    assertFalse(completeness.isEmpty());
    assertEquals(0, ((Number) ovNow.getBody().get("indexLag")).intValue());
    assertEquals(0, ((Number) ovNow.getBody().get("eventListenerFailures")).intValue());
    Map<String, Object> qStats = (Map<String, Object>) ovNow.getBody().get("queueStats");
    assertNotNull(qStats);
    assertEquals(16, ((Number) qStats.get("queueCapacity")).intValue());
    assertNotNull(ovNow.getBody().get("retryStats"));

    // 36. 验证健康探针与管理概览口径一致，同步暴露零滞后（indexLag=0）与零监听器故障（eventListenerFailures=0）
    ResponseEntity<Map> healthNow = rest.getForEntity("/api/system/health", Map.class);
    assertEquals(HttpStatus.OK, healthNow.getStatusCode());
    assertEquals(0, ((Number) healthNow.getBody().get("indexLag")).intValue());
    assertEquals(0, ((Number) healthNow.getBody().get("eventListenerFailures")).intValue());
  }

  /**
   * 构造 JSON 请求头，按需附加服务端会话 Cookie（{@code CQUPULSE_SESSION}，可为 {@code null}）与 CSRF 校验头。
   */
  private static HttpHeaders authHeaders(String cookie, String csrfHeader, String csrfToken) {
    HttpHeaders h = new HttpHeaders();
    h.setContentType(MediaType.APPLICATION_JSON);
    if (cookie != null) h.add(HttpHeaders.COOKIE, cookie);
    if (csrfHeader != null && csrfToken != null) h.add(csrfHeader, csrfToken);
    return h;
  }

  /** 从 {@code Set-Cookie} 提取首条 Cookie 的 {@code name=value} 片段（剥离属性），缺失时返回 {@code null}。 */
  private static String extractCookie(HttpHeaders headers) {
    List<String> cookies = headers.get(HttpHeaders.SET_COOKIE);
    if (cookies == null || cookies.isEmpty()) return null;
    return cookies.get(0).split(";", 2)[0];
  }
}
