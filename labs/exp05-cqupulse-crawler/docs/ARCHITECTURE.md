# CQU Pulse（重大脉动）系统架构与设计规范

## 1. 架构总览：三平面分层设计

![系统分层架构与九类设计模式装配图](diagrams/architecture.png)

![单次合规增量采集与多观察者联动时序图](diagrams/crawl-sequence.png)

**CQU Pulse** 采用前后端分离架构（Spring Boot 3.5 + JDK 17 + Apache Lucene 9.12 + H2 + Vue 3 + Vite 8），后端按职责划分为三大业务平面，彼此解耦且权限边界清晰：

1. **公开阅读与数据平面（Public Data Plane）**：`/api/articles/**`（内置 **Apache Lucene 9.12 BM25 倒排索引**与 `SmartChineseAnalyzer` 中文分词，返回实时 `relevanceScore`，含 `/suggest` 实时联想、`/rss.xml` 标准 RSS 2.0 订阅源、`/events.ics` 批量日历、`/export` 四格式按频道导出）、`/api/sources/public`、`/api/media/**`、`/api/system/architecture`、`/api/system/health` —— 免登录畅读，全链路注入 `X-Request-Id` 与 `X-Response-Time-Ms` 观测响应头。
2. **读者个人空间平面（Reader Workspace Plane）**：`/api/reader/**`（`ROLE_READER` / `ROLE_ADMIN`）—— 登录时自动合并匿名收藏，提供个人阅读偏好画像条、关键词订阅雷达（含热门一键订阅）、爬虫入库自动推送的站内命中提醒、云端收藏导出 Markdown、云端阅读笔记（支持正文划词摘录、空间内就地编辑/删除与全部笔记导出 Markdown）及阅读历史清空。
3. **爬虫调度与观测控制平面（Crawler Control Plane）**：`/api/admin/**`（仅 `ROLE_ADMIN`）—— 提供站点级并发防重锁（409 冲突保护）、默认 30 分钟定时增量采集、离线快照确定性回放、SSE 实时采集日志流、源站策略在线热调、任务日志下钻、**Lucene 倒排索引手工重建（`/api/admin/index/rebuild`）**、**按主机熔断器观测与一键复位（`/api/admin/circuit-breakers/reset`）**、一键全源合规巡检矩阵（`/api/admin/sources/compliance-audit`）、审计 JSON 导出及安全边界在线诊断器。

## 2. 九类设计模式装配矩阵（均可通过 `/api/system/architecture` 运行时自省）

| 序号 | 设计模式 | 核心接口 / 基类 | 具体实现与装配位置 | 解决的工程问题 |
|---|---|---|---|---|
| 1 | **Strategy（策略模式）** | `SiteParser` | `CQUMainSiteParser`、`CQUNewsPortalParser` | 适配 `www.cqu.edu.cn`（VSB CMS）与 `news.cqu.edu.cn`（新闻网 CMS）两套异构 DOM 结构 |
| 2 | **Factory / Registry（注册表）** | `SiteParserRegistry`、`ArticleExporterRegistry` | `CoreConfiguration` 统一自动注册 | 运行时按 `parserCode` 或 `format` 动态路由，新增站点/导出格式无需修改调用方 |
| 3 | **Decorator（5 层装饰器链）** | `HttpFetcher` | `CircuitBreakerFetcher(RetryableFetcher(ConditionalGetFetcher(RateLimitedFetcher(JdkHttpFetcher))))` | 抓取能力分层组合：礼貌按域限流、ETag/Last-Modified 304 省流、支持 `Retry-After` / 上限封顶 / ±25% 抖动的退避重试、按主机隔离的 `CLOSED → OPEN → HALF_OPEN → CLOSED` 熔断防雪崩 |
| 4 | **Chain of Responsibility（责任链）** | `ArticleProcessor` / `CleaningPipeline` | `XssSanitizeProcessor` → `UrlNormalizeProcessor` → `ImageCacheProcessor` → `MetadataExtractProcessor` → `FingerprintProcessor` | 5 阶段正文净化、外链归一化、本地防盗链缓存、日程/附件抽取、SHA-256 + 64 位 SimHash 计算（配合全库索引精确查重 + 近期 SimHash 语义查重） |
| 5 | **Template Method（模板方法）** | `AbstractCrawlPipeline` | `LiveSiteCrawlPipeline`、`OfflineFixturePipeline` | 固化「合规检查 → 抓取 → 解析 → 清洗 → 跨站去重入库 → 审计收尾」骨架，在线与离线回放复用同一核心逻辑 |
| 6 | **State（状态机）** | `CrawlJobState` / `CrawlJobStatus` | `QueuedState`、`RunningState`、`TerminalState` | 约束采集任务生命周期单向合法流转，阻断非法状态跳转 |
| 7 | **Observer（4 观察者总线）** | `CrawlEventBus` / `CrawlEventListener` | `AuditLogListener`、`SseCrawlFeedListener`、`SubscriptionAlertListener`、`LuceneIndexSyncListener` | 单个监听异常自动隔离并记录告警计数，同时驱动审计落库、管理台 SSE 实时推送、读者关键词订阅提醒与 **Lucene NRT 近实时索引更新（全量分页重建 + 批量 commit + 索引差值监控）** |
| 8 | **Builder（建造者模式）** | `ArticleSearchQuery.Builder` | `NewsController` / `NewsSearchService` | 统一构建关键词、频道、来源站点、日程/附件/收藏过滤、排序（含 `relevance` BM25 相关性排序）与边界受控分页查询 |
| 9 | **Strategy + OCP 导出引擎** | `ArticleExporter` | `CsvArticleExporter`、`JsonArticleExporter`、`IcsArticleExporter`、`RssArticleExporter` | 消除导出控制器 `if/else` 分支，支持按当前检索/频道条件一键导出安全 CSV、结构化 JSON、批量 `.ics` 与标准 RSS 2.0 订阅源 |

## 3. 安全与合规纵深防御模型

| 防护层面 | 实现类 / 配置 | 防御机制 |
|---|---|---|
| **SSRF 防护** | `SsrfUrlGuard`、`JdkHttpFetcher` | 仅放行 `*.cqu.edu.cn` 且限定 80/443 端口；禁用自动重定向，逐跳复核目标域名、DNS 解析结果与私有/环回/IPv6/云元数据 IP 段 |
| **Robots 合规** | `RobotsPolicyGuard` | 严格遵循 RFC 9309 规范，支持 `Allow`/`Disallow` 最长前缀优先；目标站点返回 HTTP `401/403` 时保守视同 `Disallow: /`（如 `lib.cqu.edu.cn`） |
| **XSS 与导出安全** | `XssSanitizeProcessor`、`SecurityConfiguration`、`ArticleExportService` | Jsoup `Safelist` 净化剥离 `<script>`/`on*`/`javascript:`；下发严格 CSP + `X-Frame-Options: DENY`；CSV 导出携带 UTF-8 BOM 并转义 `= + - @` 防公式注入 |
| **认证、权限与暴力破解防护** | `SecurityConfiguration`、`AuthRateLimiter`、`AdminRepository` | 三层 RBAC + 默认 `anyRequest().denyAll()`；OWASP 滑动窗口登录防爆破限流（超限返回 `429 RATE_LIMITED`，成功即清零）；登录轮换 `JSESSIONID` 与 CSRF Token；口令采用 PBKDF2-HMAC-SHA256 加盐哈希并强制企业级复杂度策略（8~64 位、≥3 类字符、无空格、不含账号、弱口令黑名单） |
| **SQL 注入与通配符安全** | `Database`、`ArticleRepository` | 全站原生参数化 `PreparedStatement`；模糊检索显式转义 `%` / `_` 通配符防止全库扫描 |
| **故障隔离、有界队列与生产安全** | `CircuitBreakerFetcher`、`CrawlOrchestratorService`、`CQUPulseProperties`、`RequestTraceFilter`、`ResponseLatencyAdvice` | 主机级熔断 + 有界 `ArrayBlockingQueue(16)` 满载拒收与安全释锁；支持 `cqupulse.production-mode=true` 生产模式校验（禁用默认演示口令，强制环境变量注入）；全链路注入 `X-Request-Id` 与零缓冲 `X-Response-Time-Ms`，健康探针暴露 `indexLag` 与观察者异常计数 |

## 4. 关系型数据模型（13 张嵌入式 H2 数据表）

![嵌入式 H2 关系数据模型（13 张核心表）](diagrams/data-model-er.png)

- **采集配置与可观测（3 张）**：`crawl_source`、`crawl_job`、`crawl_log`（含 `idx_crawl_log_created` 索引）
- **新闻内容与防盗链媒体（4 张）**：`news_article`（含发布时间、频道、SHA-256、归一化标题索引）、`article_attachment`、`article_source_alias`（跨站去重溯源表）、`media_asset`
- **账户与读者个人空间（6 张）**：`admin_account`、`reader_bookmark`、`reader_subscription`、`reader_alert`、`reader_note`、`reader_history`

## 5. 前端五页与同源三态信息架构

- **主页门户 (`/`)**：同一份真实数据实时渲染「重大蓝报刊版 Editorial / 绯红卡片版 Modern / 青绿情报版 Compact」三套完整对齐的布局骨架；报刊版采用「上三栏齐平头版（1 头条 + 2 并排关注 + 4 要闻）+ 下通栏自适应多列续版网格」，`10 / 15 / 25` 条分页均零缺角；本地优先命中可变字重 `Noto Serif SC` + `Noto Sans SC` 排印体系；布局切换采用原生 View Transitions API（切换器胶囊与头条主图共享元素形变），深浅色切换采用点击坐标圆形揭幕动效。
- **独立沉浸阅读器 (`/articles/:id`)**：面向普通读者去工程术语（简洁的「同步报道来源」芯片与纯净单栏排版），内置滚动进度条与剩余阅读时长估算、`Aa` 排版弹窗、带 Scroll-Spy 高亮的自动目录、**多图画廊灯箱**、正文划词摘录/带出处引文复制、Web Speech 语音朗读、专注模式、Markdown 导出、摘要卡片与 GB/T 7714 引用复制、剪报式打印版头、相关延伸阅读与全套键盘热键；管理员登录时解锁「采集透视（原始 HTML vs 清洗结果）」。
- **校园数据洞察 (`/insights`)**：交互式悬停 SVG 发文趋势图、官网 vs 新闻网双站对比、**重大学院/部处发稿活跃榜**、**多校区（A/B/C/虎溪/科学城）资讯与活动分布**、可点击频道分布、SmartCN 热词云、可切换「时间轴 / 月历视图」的学术日程、含 64 位 SimHash 十六进制指纹的跨站去重透明展板、按频道四格式导出、一键复制今日校园简报与运行时自省 9 类设计模式架构白皮书。
- **个人阅读空间 (`/me`)**：免登录畅读与游客暂存收藏前提下的可选账户体系，登录自动合并游客收藏，支持个人阅读画像频道占比条、热门关键词一键订阅与订阅雷达自动提醒、云端收藏与笔记导出 Markdown、笔记就地编辑/删除及阅读历史清空。
- **爬虫观测控制台 (`/admin`)**：管理员专属控制面，提供 KPI 看板、Lucene 索引文档数健康徽标、主机熔断器状态条与**一键复位熔断器 / 手工重建 Lucene 索引**运维入口、**源站解析字段完整度雷达（Parser Drift 改版自检）**、频道分布图、SSE 实时日志流与级别筛选/清屏、源站限流/条数在线热调、任务日志下钻与审计报告 JSON 导出、离线快照回放、一键全源合规巡检矩阵与安全边界在线沙箱诊断器。
