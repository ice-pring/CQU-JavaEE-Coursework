# CQU Pulse（重大脉动）——基于网络爬虫的校内新闻网站

《Java企业级应用》实验五项目。后端采用 **Spring Boot 3.5 + Spring Security 6 + JDK 17 `HttpClient` + Jsoup 1.18 + Apache Lucene 9.12 BM25 & SmartCN + 嵌入式 H2 文件库（13 张表）**，前端采用 **Vue 3.5 + Vue Router 4.6 + Vite 8.3**，前后端分离，详见 [系统架构与设计规范](docs/ARCHITECTURE.md)。

## 核心特性与设计创新

1. **重庆大学异构多源合规爬虫**：接入 `www.cqu.edu.cn`（重大新闻、科研动态、通知公告）与 `news.cqu.edu.cn`（综合新闻、教学科研、校园生活、学术讲座预告、通知公告简报）两套不同 CMS 的 8 个公开频道；`lib.cqu.edu.cn` 作为遵守 RFC 9309 `robots.txt` 合规跳过的正面演示源。
2. **Apache Lucene 9.12 真实 BM25 倒排索引 + 九类设计模式工程化装配**：
   - 真实 `ByteBuffersDirectory` + `SmartChineseAnalyzer` + 字段加权 `BM25Similarity`（标题 3.5× / 摘要 1.8× / 正文 1.0×），启动全量热构建、入库事件增量同步，检索结果返回实时 `relevanceScore` 并驱动 `sort=relevance` 精准相关性排序；
   - 显式落地 `Strategy`（站点解析与 CSV/JSON/ICS/RSS 四格式导出）、`Factory/Registry`、`Decorator`（5 层：限流 → 条件 304 → 指数退避重试 → **按主机隔离 `CircuitBreakerFetcher` 熔断器**）、`Chain of Responsibility`（5 阶段清洗流水线）、`Template Method`（在线采集 / 离线快照回放）、`State`（任务状态机）、`Observer`（4 观察者：审计 / SSE 实时流 / 订阅雷达 / **`LuceneIndexSyncListener`**）、`Builder`（复合检索查询），开放 `/api/system/architecture` 与 `/api/system/health` 健康探针，全链路注入 `X-Request-Id` 与 `X-Response-Time-Ms`，登录接口配备 OWASP 滑动窗口防爆破限流（`AuthRateLimiter` → `429 RATE_LIMITED`）。
3. **跨站指纹去重、结构化日程、RSS 2.0 与防盗链缓存**：基于归一化标题 + SHA-256 + 64 位 SimHash 自动归并两站同报要闻并保留溯源链；自动抽取讲座主讲人、时间、地点与原文附件，支持单场及批量 RFC 5545 `.ics` 日历导出、标准 RSS 2.0 订阅源（`/api/articles/rss.xml` + HTML `<link rel="alternate">` 自动发现）、按频道导出安全 CSV / JSON；外链图片按 SHA-256 本地缓存至 `/api/media/{hash}`。
4. **同源三态主页 + 商业级沉浸阅读器 + 校园数据洞察 + 全局命令面板**：
   - **主页门户 (`/`)**：三套完整对齐的差异化版式（「重大蓝报刊版 / 绯红卡片版 / 青绿情报版」），其中报刊版采用「上三栏齐平头版（1 头条 + 2 并排关注 + 4 要闻）+ 下通栏多列续版网格」，切换 `10 / 15 / 25` 条均零缺角；本地优先命中可变字重 **思源宋体 `Noto Serif SC` + 思源黑体 `Noto Sans SC`**；布局切换采用原生 **View Transitions API**（切换器胶囊与头条主图共享元素丝滑变形），深浅色切换采用**点击坐标圆形揭幕动效**；内置全局 `Ctrl+K / ⌘K` 命令面板、`?` 快捷键指南、可逐项关闭筛选芯片条与商业级分页。
   - **独立沉浸阅读器 (`/articles/:id`)**：面向普通读者完全去工程化，呈现居中报刊排版、同步报道来源芯片、剩余阅读时长估算、`Aa` 护眼设置、Scroll-Spy 自动目录、**多图画廊灯箱（`1 / N` 计数、`←/→` 翻图、配图微标直达）**、**正文划词摘录到笔记/带出处引文复制**、Web Speech 语音朗读、专注模式、Markdown 导出、摘要卡片与 GB/T 7714 引用复制、剪报式打印版头、相关延伸阅读与全键盘快捷键；管理员登录后额外解锁「采集透视（原始 HTML vs 清洗结果）」。
   - **校园数据洞察 (`/insights`)**：交互悬停原生 SVG 发文趋势图、双站对比、**重大学院/部处发稿活跃榜（实体抽取）**、**A/B/C/虎溪/科学城多校区资讯与活动分布**、可点击频道分布、SmartCN 热词云、可切换「时间轴 / 月历视图」的学术日程、按频道四格式导出、含 64 位 SimHash 十六进制指纹的跨站去重展板、一键复制今日校园 Markdown 简报与 9 大设计模式架构白皮书。
5. **免登录畅读 + 可选读者个人空间 (`/me`) + 可观测爬虫控制台 (`/admin`)**：
   - **三层 RBAC**：新闻阅读、检索与游客暂存收藏免登录开放；注册/登录（自动合并游客收藏 + 企业级强口令策略）解锁 `ROLE_READER` 个人阅读画像占比条、关键词订阅雷达、Observer 自动推送提醒、云端收藏与笔记导出 Markdown 及阅读历史管理；`ROLE_ADMIN` 保护的 `/admin` 提供 409 并发防重锁、SSE 实时日志流、**源站解析字段完整度雷达（Parser Drift 改版自检）**、**Lucene 倒排索引手工重建与熔断器一键复位**、源站策略热调、任务日志下钻、审计报告 JSON 导出、离线回放、一键全源合规巡检矩阵与安全边界在线诊断器。

## 实测验证结果（2026-11-28 真实校内双轮实采与浏览器回归）

- **真实校内数据入库**：`.runtime/data` 已完成就地刷新，含 65 篇真实重庆大学新闻、13 篇官网/新闻网跨站去重归并、180 张 SHA-256 本地缓存图片、4 份自动抽取附件、17 条批量 `.ics` 校园日程事件。
- **增量省流提速**：首轮全量采集 `232.24s` → 次轮 ETag / Last-Modified 条件短路 `8.95s`（**25.95× 提速**，8/8 频道全命中）。
- **正文隔离与作者提取**：真实库全部 35 篇 `news.cqu.edu.cn` 正文面包屑脏数据 `0/35`，学院与作者精准识别率 `35/35`。
- **自动化测试与浏览器实渲染巡检**：**31 项后端单元测试 + 1 项 36 步端到端集成测试（共 32 项测试）全部通过**（覆盖无上限游标分页索引重建、全库精确查重、观察者异常可观测、Retry-After 与抖动退避、有界任务队列及生产模式默认口令防呆校验）；Desktop (`1440×900`) 与 Mobile (`390×844`) 浅/深色全页面实渲染 0 控制台报错、0 失败网络请求、0 破图、0 横向溢出；源码卫生核验 `System.out = 0`、`TODO/FIXME = 0`、`start.ps1` AST 语法错误 `0`。

## 一键启动方式

### 运行环境

- Windows 10/11，并使用 PowerShell 运行 `start.ps1`。
- JDK 17 或更高版本，且 `java` 可从命令行调用。
- Apache Maven 3.x，且 `mvn.cmd` 可从命令行调用；若配置了项目脚本中的本地 Maven 路径，则优先使用该版本。
- Node.js 20.19+（20.x）、22.13+（22.x）或 23.5+，并可调用 `npm`；建议使用受支持的 LTS 版本。
- 运行 UI 冒烟测试还需要 Chromium，可通过 `npx playwright install chromium` 安装。
- 压缩包不包含预编译 JAR 或 `node_modules`。首次启动会构建后端并安装前端依赖；依赖未缓存时需要联网下载。真实在线采集也需要网络连接。

解压后，在包含 `start.ps1` 的项目根目录运行：

```powershell
.\start.ps1
```

- 自动清理旧的 `cqupulse-api` 进程并按源码变动检测重打 fat JAR；
- 后端运行于 `http://127.0.0.1:9085`（日志重定向至 `.runtime/backend-stdout.log` 与 `backend-stderr.log`，数据目录 `.runtime/data`）；
- 待后端健康探针 `/api/system/health` 返回 HTTP 200 并打印实时库指标后，自动启动 Vite 前端开发服务 `http://127.0.0.1:5315`。

> 演示快捷账号（登录表单默认留空，可点击页面下方快捷按钮体验）：
> - 校园读者：`20240001` / `Demo123!`（`ROLE_READER`）
> - 平台管理员：`admin` / `Demo123!`（`ROLE_ADMIN`）

## 前端 UI 冒烟测试

测试通过 Playwright 启动独立 Vite 服务，并模拟 `/api` 响应，不需要启动后端或连接真实爬虫站点。

```powershell
Set-Location frontend
npm ci
npx playwright install chromium
npm run test:ui
```

覆盖主页渲染、快捷键指南、命令面板过滤、皮肤切换和移动视口横向溢出检查。
