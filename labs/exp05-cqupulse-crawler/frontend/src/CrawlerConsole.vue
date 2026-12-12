<script setup>
/**
 * 爬虫调度与可观测安全控制台（CrawlerConsole）。
 * 仅允许 `ROLE_ADMIN` 访问；提供策略源站管控、SSE 实时日志流（登出/卸载时关闭）及安全合规在线诊断。
 */
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { apiRequest, authState, fetchSession, loginAdmin, logoutAdmin } from './api.js'
import StyleSwitcher from './StyleSwitcher.vue'
import AppFooter from './AppFooter.vue'

const router = useRouter()

// 管理员登录门禁状态
const username = ref('')
const password = ref('')
const showPwd = ref(false)
const loginError = ref('')
const loginBusy = ref(false)

// 控制台核心观测与运维数据
// 总览聚合指标（KPI、熔断器、队列、索引差值与 Parser Drift 雷达）
const overview = ref(null)
// /api/system/health 健康探针数据
const sysHealth = ref(null)
const sources = ref([])
const jobs = ref([])
const logs = ref([])
// SSE 实时事件滑窗（倒序存储，上限 80 条防 DOM 膨胀）
const sseEvents = ref([])
const sseConnected = ref(false)
const actionNotice = ref('')
const actionError = ref('')
// 异步采集 / 离线回放执行态（防重复点击）
const busy = ref(false)
// 日志级别过滤：ALL / OK / HTTP / INFO / WARN / ERROR
const logFilter = ref('ALL')

// 以最大频道篇数为 100% 基准归一化进度条宽度
const channelBars = computed(() => {
  const counts = overview.value?.channelCounts || {}
  const entries = Object.entries(counts)
  const max = Math.max(1, ...entries.map(([, v]) => Number(v) || 0))
  return entries.map(([name, val]) => ({
    name,
    count: Number(val) || 0,
    pct: Math.round(((Number(val) || 0) * 100) / max),
  }))
})

// 按选中日志级别过滤内存 SSE 实时流
const filteredSse = computed(() =>
  logFilter.value === 'ALL' ? sseEvents.value : sseEvents.value.filter((e) => e.level === logFilter.value)
)

// 以 stage|message 复合键剔除已在实时 SSE 流中展示的重复历史日志，最多保留 30 条
const filteredDbLogs = computed(() => {
  const sseKeys = new Set(sseEvents.value.map((e) => `${e.stage}|${e.message}`))
  const base = logFilter.value === 'ALL' ? logs.value : logs.value.filter((l) => l.level === logFilter.value)
  return base.filter((l) => !sseKeys.has(`${l.stage}|${l.message}`)).slice(0, 30)
})

// 安全诊断沙盒与源站/任务编辑状态
// 默认指向合规跳过演示源（图书馆）与含危险载荷的 XSS 示例
const diagUrl = ref('https://lib.cqu.edu.cn/index')
const diagHtml = ref('<p onclick="steal()">重庆大学通知正文</p><script>alert("XSS")<' + '/script><a href="javascript:alert(1)">危险链接</a>')
const diagResult = ref(null)
// 全源批量合规巡检矩阵结果
const complianceAudit = ref(null)
const auditBusy = ref(false)
const rebuildIndexBusy = ref(false)
const resetCbBusy = ref(false)

// 源站内联限流编辑态与历史任务明细下钻态
const editingSourceId = ref(null)
const editIntervalMs = ref(1200)
const editMaxItems = ref(10)
const selectedJob = ref(null)
const selectedJobLogs = ref([])
const jobLogsLoading = ref(false)

// 原生 EventSource 句柄，登出与卸载时统一关闭防连接泄漏
let eventSource = null

// 管理员认证与会话生命周期

/** 管理员登录后清空明文口令，随即拉取全量观测数据并建立 SSE 连接 */
async function doLogin() {
  loginBusy.value = true
  loginError.value = ''
  try {
    await loginAdmin(username.value, password.value)
    username.value = ''
    password.value = ''
    showPwd.value = false
    await loadAll()
    connectSse()
  } catch (e) {
    loginError.value = e.message || '登录失败'
  } finally {
    loginBusy.value = false
  }
}

// 答辩演示快捷登录入口（预置管理员凭据）
function quickAdminDemo() {
  username.value = 'admin'
  password.value = 'Demo123!'
  doLogin()
}

/** 登出前先关闭 SSE 长连接，再注销后端 Session 并重置状态 */
async function doLogout() {
  disconnectSse()
  await logoutAdmin()
  username.value = ''
  password.value = ''
  showPwd.value = false
  overview.value = null
}

// 全量数据拉取与 SSE 实时事件流

/** 并发拉取控制面总览、源站、历史任务、审计日志与健康探针 */
async function loadAll() {
  if (!authState.authenticated) return
  try {
    const [ov, srcs, jbs, lgs, hlth] = await Promise.all([
      apiRequest('/api/admin/overview'),
      apiRequest('/api/admin/sources'),
      apiRequest('/api/admin/crawl/jobs?limit=15'),
      apiRequest('/api/admin/crawl/logs?limit=40'),
      apiRequest('/api/system/health').catch(() => null),
    ])
    overview.value = ov
    sources.value = srcs
    jobs.value = jbs
    logs.value = lgs
    sysHealth.value = hlth
  } catch (e) {
    actionError.value = e.message
  }
}

/** 建立 SSE 长连接订阅采集事件（80 条滑窗），收到终态或合规拦截事件时刷新总览 */
function connectSse() {
  disconnectSse()
  if (!authState.authenticated) return
  eventSource = new EventSource('/api/admin/crawl/events')
  eventSource.addEventListener('connected', () => {
    sseConnected.value = true
  })
  eventSource.addEventListener('crawl', (ev) => {
    try {
      const item = JSON.parse(ev.data)
      sseEvents.value.unshift(item)
      if (sseEvents.value.length > 80) sseEvents.value.pop()
      // 终态或合规阻断事件自动触发全量刷新以同步 KPI 与任务表
      if (item.stage === 'COMPLETE' || item.stage === 'CONDITIONAL_304' || item.stage === 'ROBOTS_GUARD') {
        loadAll()
      }
    } catch {
      // 忽略单条非 JSON 心跳或格式异常帧，保持长连接不中断
    }
  })
  eventSource.onerror = () => {
    sseConnected.value = false
  }
}

/** 关闭并置空当前 SSE 连接，防止离开页面后维持后台长连接 */
function disconnectSse() {
  if (eventSource) {
    eventSource.close()
    eventSource = null
  }
  sseConnected.value = false
}

// 爬虫调度、策略源站管理与任务下钻

/** 异步触发单源或全频道采集（ignoreHttpCache=true 时强制绕过 304 协商） */
async function triggerCrawl(sourceCode = 'ALL', ignoreHttpCache = false) {
  actionNotice.value = ''
  actionError.value = ''
  busy.value = true
  try {
    const res = await apiRequest('/api/admin/crawl/run', {
      method: 'POST',
      body: { sourceCode, ignoreHttpCache },
    })
    actionNotice.value = `已受理异步采集任务：${res.sources.join(', ')}（实时进度见右侧 SSE 日志流）`
    // 延迟 1.2s 刷新一次以捕获快速完成的任务记录，后续进度由 SSE 事件驱动刷新
    setTimeout(loadAll, 1200)
  } catch (e) {
    actionError.value = e.message
  } finally {
    busy.value = false
  }
}

/** 触发本地离线快照确定性回放，无外网验证去重、XSS 净化与 robots 阻断 */
async function runOfflineReplay() {
  actionNotice.value = ''
  actionError.value = ''
  busy.value = true
  try {
    const res = await apiRequest('/api/admin/crawl/offline-replay', { method: 'POST' })
    actionNotice.value = `离线快照确定性回放完成，共执行 ${res.replayed} 个管道任务（含双站去重、XSS 净化与 robots 合规跳过验证）。`
    await loadAll()
  } catch (e) {
    actionError.value = e.message
  } finally {
    busy.value = false
  }
}

/** 切换后台定时自动增量采集调度器启停状态 */
async function toggleSchedule() {
  if (!overview.value) return
  try {
    const res = await apiRequest('/api/admin/crawl/schedule', {
      method: 'POST',
      body: { enabled: !overview.value.scheduleEnabled },
    })
    overview.value.scheduleEnabled = res.scheduleEnabled
  } catch (e) {
    actionError.value = e.message
  }
}

/** 切换单个数据源启用/停用状态（合规演示源禁止修改） */
async function toggleSourceEnabled(src) {
  try {
    await apiRequest(`/api/admin/sources/${src.id}`, {
      method: 'PUT',
      body: {
        enabled: !src.enabled,
        minIntervalMs: src.minIntervalMs,
        maxItems: src.maxItems,
      },
    })
    await loadAll()
  } catch (e) {
    actionError.value = e.message
  }
}

/** 清空数据源 ETag / Last-Modified 缓存，使下次采集绕过 304 执行全量抓取 */
async function clearCache(src) {
  await apiRequest(`/api/admin/sources/${src.id}/clear-cache`, { method: 'POST' })
  actionNotice.value = `已清空「${src.name}」的 ETag / Last-Modified 缓存，下次采集将执行完整拉取。`
  await loadAll()
}

/** 展开源站内联策略表单并回显当前限流参数 */
function startEditSource(src) {
  editingSourceId.value = src.id
  editIntervalMs.value = src.minIntervalMs
  editMaxItems.value = src.maxItems
}

/** 保存数据源礼貌限流间隔与单次抓取上限 */
async function saveSourcePolicy(src) {
  try {
    await apiRequest(`/api/admin/sources/${src.id}`, {
      method: 'PUT',
      body: {
        enabled: src.enabled,
        minIntervalMs: Number(editIntervalMs.value),
        maxItems: Number(editMaxItems.value),
      },
    })
    editingSourceId.value = null
    actionNotice.value = `已更新「${src.name}」策略：礼貌间隔 ${editIntervalMs.value}ms，单次上限 ${editMaxItems.value} 篇。`
    await loadAll()
  } catch (e) {
    actionError.value = e.message
  }
}

/** 下钻拉取单次历史采集任务的逐步审计轨迹（上限 120 条） */
async function inspectJob(job) {
  selectedJob.value = job
  jobLogsLoading.value = true
  selectedJobLogs.value = []
  try {
    selectedJobLogs.value = await apiRequest(`/api/admin/crawl/jobs/${job.id}/logs?limit=120`)
  } catch (e) {
    actionError.value = e.message
  } finally {
    jobLogsLoading.value = false
  }
}

// 安全诊断、索引重建、熔断器复位与导出

/** 现场验真 SSRF 白名单、robots.txt 规则与 Jsoup XSS 净化 */
async function runDiagnose(presetUrl) {
  if (presetUrl) diagUrl.value = presetUrl
  diagResult.value = await apiRequest('/api/admin/crawl/diagnose', {
    method: 'POST',
    body: { url: diagUrl.value, dirtyHtml: diagHtml.value },
  })
  await loadAll()
}

/** 对全部已注册源站执行 SSRF + RFC 9309 robots.txt 批量合规巡检 */
async function runComplianceAudit() {
  auditBusy.value = true
  actionError.value = ''
  try {
    complianceAudit.value = await apiRequest('/api/admin/sources/compliance-audit', { method: 'POST' })
    actionNotice.value = `全源合规巡检完成：共 ${complianceAudit.value.total} 源，放行 ${complianceAudit.value.allowed} 源，合规阻断 ${complianceAudit.value.blocked} 源。`
    await loadAll()
  } catch (e) {
    actionError.value = e.message || '合规巡检失败'
  } finally {
    auditBusy.value = false
  }
}

/** 手动全量重建 Apache Lucene BM25 中文倒排索引（消除 indexLag 差值） */
async function rebuildLuceneIndex() {
  rebuildIndexBusy.value = true
  actionNotice.value = ''
  actionError.value = ''
  try {
    const res = await apiRequest('/api/admin/index/rebuild', { method: 'POST' })
    actionNotice.value = `Apache Lucene BM25 倒排索引全量重建完成：共 ${res.indexedDocs} 篇，耗时 ${res.elapsedMs}ms。`
    await loadAll()
  } catch (e) {
    actionError.value = e.message || '重建 Lucene 索引失败'
  } finally {
    rebuildIndexBusy.value = false
  }
}

/** 将所有主机的 CircuitBreakerFetcher 熔断器复位为 CLOSED 状态 */
async function resetCircuitBreakers() {
  resetCbBusy.value = true
  actionNotice.value = ''
  actionError.value = ''
  try {
    await apiRequest('/api/admin/circuit-breakers/reset', { method: 'POST' })
    actionNotice.value = '全部主机熔断器（CircuitBreakerFetcher）已手动复位为 CLOSED 状态。'
    await loadAll()
  } catch (e) {
    actionError.value = e.message || '复位熔断器失败'
  } finally {
    resetCbBusy.value = false
  }
}

/** 清空当前屏幕 SSE 缓冲（不影响数据库已落盘日志） */
function clearSseStream() {
  sseEvents.value = []
}

/** 打包导出控制面总览、源站配置、历史任务与合规巡检矩阵为 JSON 审计报告 */
function exportAuditJson() {
  const payload = {
    exportedAt: new Date().toISOString(),
    overview: overview.value,
    sources: sources.value,
    recentJobs: jobs.value,
    complianceAudit: complianceAudit.value,
  }
  // 创建临时 Blob URL 触发 JSON 下载并立即释放对象引用
  const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `CQUPulse-crawl-audit-${new Date().toISOString().slice(0, 10)}.json`
  link.click()
  URL.revokeObjectURL(url)
}

// 完整率 / 健康度语义告警阈值：≥95 正常、≥75 预警、<75 异常
function healthClass(score) {
  const s = Number(score || 0)
  if (s >= 95) return 'status-ok'
  if (s >= 75) return 'status-warn'
  return 'status-err'
}

// 提取 ISO 时间戳中的 HH:mm:ss 用于终端紧凑显示
function fmtTime(dt) {
  return dt ? String(dt).replace('T', ' ').slice(11, 19) : ''
}

// 挂载时校验最新会话，仅 ADMIN 自动加载控制台数据并订阅 SSE 流
onMounted(async () => {
  await fetchSession()
  if (authState.authenticated && authState.role === 'ADMIN') {
    await loadAll()
    connectSse()
  }
})

// 卸载时务必关闭 EventSource，防止后台 HTTP 长连接泄漏
onUnmounted(() => {
  disconnectSse()
})
</script>

<template>
  <div class="console-shell">
    <!-- 管理员身份认证门禁（要求 ROLE_ADMIN 角色，普通读者已登录也会提示切换账号） -->
    <div v-if="!authState.authenticated || authState.role !== 'ADMIN'" class="login-wrap">
      <div class="login-card">
        <div class="login-top">
          <button class="btn" @click="router.push('/')">← 返回新闻门户</button>
          <StyleSwitcher />
        </div>
        <h1 class="title-font login-title">CQU Pulse · 爬虫观测控制台</h1>
        <p class="muted-sm">
          控制面接口（<code>/api/admin/**</code>）受 Spring Security <code>ROLE_ADMIN</code> 角色校验、会话轮换与 CSRF 双重保护。
          <span v-if="authState.authenticated && authState.role !== 'ADMIN'" class="status-warn">
            当前已登录读者账号「{{ authState.displayName }}」，请切换管理员账号继续。
          </span>
        </p>
        <form class="login-form" @submit.prevent="doLogin">
          <label>
            <span>管理员账号</span>
            <input v-model="username" autocomplete="username" placeholder="请输入管理员账号" required />
          </label>
          <label>
            <span>登录口令</span>
            <div style="display:flex;gap:6px">
              <input v-model="password" :type="showPwd ? 'text' : 'password'" autocomplete="current-password" placeholder="8~64位，含大小写、数字、符号至少3类" style="flex:1" required />
              <button type="button" class="btn" @click="showPwd = !showPwd">{{ showPwd ? '隐藏' : '显示' }}</button>
            </div>
          </label>
          <div v-if="loginError" class="status-err" style="font-size:13px">{{ loginError }}</div>
          <button type="submit" class="btn btn-primary" :disabled="loginBusy">
            {{ loginBusy ? '正在验证...' : '登录爬虫控制台' }}
          </button>
        </form>
        <div class="demo-hint">
          <span class="mono">演示快捷入口：</span>
          <button type="button" class="btn" @click="quickAdminDemo">一键登录演示管理员 (admin)</button>
        </div>
      </div>
    </div>

    <!-- 管理员认证通过后的可观测主控制台 -->
    <div v-else class="console-main">
      <!-- 顶部控制栏：SSE 连通态、系统健康探针与全量调度运维按钮 -->
      <header class="con-header">
        <div>
          <div class="con-title-row">
            <h1 class="title-font con-title">CQU Pulse · 爬虫调度与可观测工作台</h1>
            <span class="pill mono">{{ sseConnected ? '● SSE 实时流已连接' : '○ SSE 重连中' }}</span>
            <span v-if="sysHealth" class="pill pill-secondary mono">
              {{ sysHealth.status }} · {{ sysHealth.database }} · Lucene {{ sysHealth.indexedDocs }} 篇
            </span>
          </div>
          <div class="muted-xs mono">
            白名单 *.cqu.edu.cn · 礼貌限流 ≥1200ms · 304 ETag · 主机熔断器 · Lucene BM25 · SimHash 去重
          </div>
        </div>
        <div class="con-actions">
          <StyleSwitcher />
          <button class="btn" @click="router.push('/')">← 前台新闻</button>
          <button class="btn" @click="router.push('/insights')">📊 校园洞察</button>
          <button class="btn" :disabled="rebuildIndexBusy" @click="rebuildLuceneIndex">
            {{ rebuildIndexBusy ? '重建中...' : '🔄 重建 Lucene 索引' }}
          </button>
          <button class="btn btn-secondary" :disabled="busy" @click="runOfflineReplay">离线快照回放</button>
          <button class="btn btn-primary" :disabled="busy" @click="triggerCrawl('ALL', false)">▶ 增量同步全部频道</button>
          <button class="btn" @click="doLogout">退出 ({{ authState.username }})</button>
        </div>
      </header>

      <!-- 运维操作结果提示与错误横幅 -->
      <div v-if="actionNotice" class="banner banner-ok">{{ actionNotice }}</div>
      <div v-if="actionError" class="banner banner-err">{{ actionError }}</div>

      <!-- 核心 KPI 指标条（总入库 / HTTP 304 省流命中率 / 合规拦截数 / 后台定时调度开关） -->
      <section v-if="overview" class="kpi-grid">
        <div class="kpi-card">
          <div class="muted-xs">累计入库新闻</div>
          <div class="kpi-val mono">{{ overview.totalArticles }}</div>
          <div class="kpi-sub">跨站去重合并 {{ overview.totalMergedDuplicates }} 篇</div>
        </div>
        <div class="kpi-card">
          <div class="muted-xs">HTTP 304 省流命中率</div>
          <div class="kpi-val mono">{{ overview.hit304Rate }}%</div>
          <div class="kpi-sub">ETag / Last-Modified 条件请求</div>
        </div>
        <div class="kpi-card">
          <div class="muted-xs">合规与安全拦截</div>
          <div class="kpi-val mono">{{ overview.complianceBlocks }}</div>
          <div class="kpi-sub">robots.txt / SSRF 审计记录</div>
        </div>
        <div class="kpi-card">
          <div class="muted-xs">后台定时自动增量</div>
          <div class="kpi-val mono">{{ overview.scheduleEnabled ? '已开启' : '已暂停' }}</div>
          <div class="kpi-sub">
            每 {{ overview.scheduleIntervalMinutes }} 分钟 ·
            <button class="inline-link" @click="toggleSchedule">{{ overview.scheduleEnabled ? '点击暂停' : '点击开启' }}</button>
          </div>
        </div>
      </section>

      <!-- 校内频道入库分布条形图 + 主机熔断器与队列/重试/索引差值运行态遥测 -->
      <section v-if="channelBars.length" class="panel">
        <div class="panel-head">
          <strong>各校内频道入库分布统计（实时 H2 聚合）</strong>
          <span class="muted-xs mono">本地防盗链缓存图片 {{ overview.totalCachedImages }} 张 · 抽取附件 {{ overview.totalAttachments }} 份</span>
        </div>
        <div class="bar-grid">
          <div v-for="b in channelBars" :key="b.name" class="bar-row">
            <span class="bar-name">{{ b.name }}</span>
            <div class="bar-track">
              <div class="bar-fill" :style="{ width: b.pct + '%' }"></div>
            </div>
            <span class="bar-val mono">{{ b.count }} 篇</span>
          </div>
        </div>
        <!-- 主机熔断器、任务队列、索引差值与重试统计遥测条 -->
        <div class="cb-strip mono">
          <span class="muted-xs">主机熔断器（CircuitBreakerFetcher）：</span>
          <template v-if="overview.circuitBreakers && Object.keys(overview.circuitBreakers).length">
            <span
              v-for="(cb, host) in overview.circuitBreakers"
              :key="host"
              class="pill"
              :class="cb.state === 'CLOSED' ? '' : 'pill-secondary'"
            >
              {{ host }}: {{ cb.state }} (连续失败 {{ cb.consecutiveFailures }} / 累计熔断 {{ cb.totalTrips }})
            </span>
          </template>
          <span v-else class="pill">ALL HOSTS: CLOSED（待采集探测）</span>
          <span v-if="overview.queueStats" class="pill pill-muted">
            队列：运行 {{ overview.queueStats.activeWorkers }}/{{ overview.queueStats.maxWorkers }} · 排队 {{ overview.queueStats.queuedTasks }}/{{ overview.queueStats.queueCapacity }}
          </span>
          <span v-if="overview.indexLag !== undefined" class="pill" :class="overview.indexLag > 0 ? 'pill-secondary' : 'pill-muted'">
            索引差值 {{ overview.indexLag }}
          </span>
          <span v-if="overview.eventListenerFailures !== undefined" class="pill" :class="overview.eventListenerFailures > 0 ? 'pill-secondary' : 'pill-muted'">
            观察者异常 {{ overview.eventListenerFailures }}
          </span>
          <span v-if="overview.retryStats" class="pill pill-muted">
            重试 {{ overview.retryStats.totalRetries }} (Retry-After {{ overview.retryStats.retryAfterHonored }})
          </span>
          <button class="btn cb-reset-btn" :disabled="resetCbBusy" @click="resetCircuitBreakers">
            {{ resetCbBusy ? '复位中...' : '↺ 复位熔断器' }}
          </button>
        </div>
      </section>

      <!-- 源站解析字段完整度雷达（Parser Drift 目标站点改版自检） -->
      <section v-if="overview?.fieldCompleteness?.length" class="panel">
        <div class="panel-head">
          <strong>源站解析字段完整度雷达（Parser Drift 改版自检）</strong>
          <span class="muted-xs mono">实时监测目标站点改版导致的字段丢失风险（阈值：标题/日期≥95%，正文≥85%）</span>
        </div>
        <div class="table-wrap">
          <table class="job-table mono">
            <thead>
              <tr>
                <th>数据源频道</th>
                <th>入库篇数</th>
                <th>标题完整率</th>
                <th>发布日期</th>
                <th>作者/单位</th>
                <th>正文提取</th>
                <th>含配图率</th>
                <th>改版监测</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="fc in overview.fieldCompleteness" :key="fc.sourceCode">
                <td>{{ fc.sourceName }}</td>
                <td>{{ fc.articles }}</td>
                <td :class="healthClass(fc.titlePct)">{{ fc.titlePct }}%</td>
                <td :class="healthClass(fc.datePct)">{{ fc.datePct }}%</td>
                <td :class="fc.authorPct >= 70 ? 'status-ok' : 'status-warn'">{{ fc.authorPct }}%</td>
                <td :class="healthClass(fc.bodyPct)">{{ fc.bodyPct }}%</td>
                <td>{{ fc.imagePct }}%</td>
                <td>
                  <span class="pill" :class="fc.status === 'HEALTHY' ? '' : 'pill-secondary'">
                    {{ fc.status === 'HEALTHY' ? '正常 · HEALTHY' : '需核查 · DRIFT' }}
                  </span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </section>

      <!-- 中部双栏核心区：左栏 Strategy 策略源站控制 / 右栏 Observer + SSE 实时日志终端 -->
      <section class="mid-grid">
        <!-- 左栏：策略模式数据源管控（触发采集 / 启停 / 内联编辑礼貌间隔 / 清 ETag 缓存） -->
        <div class="panel">
          <div class="panel-head">
            <strong>校内数据源与解析策略（Strategy Pattern）</strong>
            <button class="btn" @click="triggerCrawl('ALL', true)">强制全量复抓</button>
          </div>
          <div class="src-list">
            <div v-for="s in sources" :key="s.id" class="src-item">
              <div class="src-info">
                <div class="src-name-row">
                  <strong>{{ s.siteName }} · {{ s.name }}</strong>
                  <span class="pill pill-muted mono">{{ s.parserCode }}</span>
                  <span v-if="s.complianceDemo" class="pill pill-secondary">合规演示</span>
                </div>
                <div class="muted-xs mono">{{ s.listUrl }}</div>
                <div class="muted-xs">
                  状态：<strong>{{ s.lastStatus }}</strong> ·
                  健康度 <strong :class="healthClass(s.lastHealthScore)">{{ s.lastHealthScore }}%</strong> ·
                  限流 {{ s.minIntervalMs }}ms
                  <span v-if="s.lastEtag" class="mono"> · ETag 已缓存</span>
                </div>
              </div>
              <div class="src-btns">
                <button class="btn" @click="triggerCrawl(s.code, false)">采集</button>
                <button v-if="!s.complianceDemo" class="btn" @click="toggleSourceEnabled(s)">
                  {{ s.enabled ? '停用' : '启用' }}
                </button>
                <button v-if="!s.complianceDemo" class="btn" @click="editingSourceId === s.id ? editingSourceId = null : startEditSource(s)">
                  {{ editingSourceId === s.id ? '取消' : '参数' }}
                </button>
                <button v-if="s.lastEtag" class="btn" @click="clearCache(s)">清缓存</button>
              </div>
              <!-- 内联策略参数编辑器（修改礼貌限流间隔与单次抓取篇数上限） -->
              <div v-if="editingSourceId === s.id" class="src-editor">
                <label class="muted-xs">限流间隔(ms)
                  <input type="number" v-model.number="editIntervalMs" min="800" max="60000" step="100" class="mono" />
                </label>
                <label class="muted-xs">单次上限(篇)
                  <input type="number" v-model.number="editMaxItems" min="1" max="30" class="mono" />
                </label>
                <button class="btn btn-primary" @click="saveSourcePolicy(s)">保存策略</button>
              </div>
            </div>
          </div>
        </div>

        <!-- 右栏：实时 SSE 采集事件流终端（支持按级别过滤与清屏，下方无缝衔接去重后的历史日志） -->
        <div class="panel">
          <div class="panel-head">
            <strong>实时采集事件流（Observer + SseEmitter）</strong>
            <div class="log-filters">
              <button v-for="lv in ['ALL', 'OK', 'HTTP', 'INFO', 'WARN', 'ERROR']" :key="lv"
                class="lv-pill mono" :class="{ active: logFilter === lv }" @click="logFilter = lv">
                {{ lv }}
              </button>
              <button class="btn" @click="loadAll">刷新</button>
              <button v-if="sseEvents.length" class="btn" @click="clearSseStream">清屏</button>
            </div>
          </div>
          <div class="sse-terminal mono">
            <div v-if="!filteredSse.length && !filteredDbLogs.length" class="muted-xs">当前级别暂无日志记录，点击“增量同步全部频道”或切换 ALL 查看。</div>
            <div v-for="(ev, i) in filteredSse" :key="'sse-' + i" class="log-line">
              <span class="muted-xs">{{ fmtTime(ev.timestamp) }}</span>
              <span :class="'lv-' + ev.level">{{ ev.level }}</span>
              <span>[{{ ev.stage }}] {{ ev.message }}</span>
            </div>
            <div v-for="lg in filteredDbLogs" :key="'db-' + lg.id" class="log-line log-hist">
              <span class="muted-xs">{{ fmtTime(lg.createdAt) }}</span>
              <span :class="'lv-' + lg.level">{{ lg.level }}</span>
              <span>[{{ lg.sourceCode }}/{{ lg.stage }}] {{ lg.message }}</span>
            </div>
          </div>
        </div>
      </section>

      <!-- 在线安全与合规边界检测沙盒（SSRF 白名单 / RFC 9309 robots.txt / Jsoup XSS 现场验真） -->
      <section class="panel">
        <div class="panel-head">
          <strong>安全与合规边界在线检测器（SSRF 白名单 / robots.txt / Jsoup XSS 现场验真）</strong>
          <div class="preset-btns">
            <button class="btn btn-secondary" :disabled="auditBusy" @click="runComplianceAudit">
              {{ auditBusy ? '巡检中...' : '🛡 一键全源合规巡检' }}
            </button>
            <button class="btn" @click="runDiagnose('https://lib.cqu.edu.cn/index')">测图书馆 robots 跳过</button>
            <button class="btn" @click="runDiagnose('http://127.0.0.1:9085/api/admin/overview')">测内网 SSRF 拦截</button>
            <button class="btn" @click="runDiagnose('https://www.cqu.edu.cn/zdxw.htm')">测官网白名单放行</button>
          </div>
        </div>
        <div class="diag-grid">
          <div class="diag-inputs">
            <label class="diag-field">
              <span>待检测目标 URL（校验 SSRF 与 robots.txt）</span>
              <input v-model="diagUrl" class="mono" />
            </label>
            <label class="diag-field">
              <span>待净化脏 HTML 片段（校验 Jsoup Safelist 防 XSS）</span>
              <textarea v-model="diagHtml" rows="3" class="mono"></textarea>
            </label>
            <button class="btn btn-primary" @click="runDiagnose()">执行实时安全诊断</button>
          </div>

          <!-- 实时诊断输出（SSRF / Robots / Jsoup XSS 净化结果） -->
          <div class="diag-output mono" v-if="diagResult">
            <div class="diag-res-row">
              <strong>SSRF 守卫：</strong>
              <span :class="diagResult.ssrf?.allowed ? 'status-ok' : 'status-err'">
                {{ diagResult.ssrf?.code }} — {{ diagResult.ssrf?.reason }}
              </span>
            </div>
            <div class="diag-res-row">
              <strong>Robots 守卫：</strong>
              <span :class="diagResult.robots?.allowed ? 'status-ok' : 'status-warn'">
                {{ diagResult.robots?.code }} — {{ diagResult.robots?.reason }}
              </span>
            </div>
            <div class="diag-res-row" v-if="diagResult.xssAfter !== undefined">
              <strong>XSS 净化后输出（{{ diagResult.xssStripped ? '已剥离危险载荷' : '无变更' }}）：</strong>
              <pre class="mini-pre">{{ diagResult.xssAfter }}</pre>
            </div>
          </div>
          <div v-else class="diag-output muted-xs">点击上方快捷场景或“执行实时安全诊断”，现场验证安全边界并写入审计日志。</div>
        </div>

        <!-- 全源批量合规巡检结果矩阵 -->
        <div v-if="complianceAudit" class="audit-matrix">
          <div class="audit-hd">
            <strong>全源合规巡检矩阵（放行 {{ complianceAudit.allowed }} / 阻断 {{ complianceAudit.blocked }} / 总计 {{ complianceAudit.total }}）</strong>
            <button class="btn" @click="complianceAudit = null">✕ 收起</button>
          </div>
          <div class="table-wrap">
            <table class="job-table mono">
              <thead>
                <tr>
                  <th>源站频道</th>
                  <th>域名</th>
                  <th>SSRF 白名单</th>
                  <th>RFC 9309 Robots</th>
                  <th>综合判定</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="item in complianceAudit.items" :key="item.code">
                  <td>{{ item.siteName }} · {{ item.name }}</td>
                  <td>{{ item.host }}</td>
                  <td :class="item.ssrf?.allowed ? 'status-ok' : 'status-err'">{{ item.ssrf?.code }}</td>
                  <td :class="item.robots?.allowed ? 'status-ok' : 'status-warn'">{{ item.robots?.code }}</td>
                  <td>
                    <span class="pill" :class="item.overallAllowed ? '' : 'pill-secondary'">
                      {{ item.overallAllowed ? 'ALLOW' : 'COMPLIANCE_BLOCK' }}
                    </span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
      </section>

      <!-- 历史采集任务审计表与 JSON 审计报告导出 -->
      <section class="panel">
        <div class="panel-head">
          <strong>历史采集任务记录（点击任意任务行下钻查看逐步审计日志）</strong>
          <button class="btn" @click="exportAuditJson">⬇ 导出审计报告 JSON</button>
        </div>
        <div class="table-wrap">
          <table class="job-table mono">
            <thead>
              <tr>
                <th>#</th>
                <th>源站频道</th>
                <th>触发</th>
                <th>状态</th>
                <th>耗时</th>
                <th>抓页 / 304</th>
                <th>新增 / 去重 / 跳过</th>
                <th>健康度</th>
                <th>摘要</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="j in jobs" :key="j.id" class="job-row" :class="{ selected: selectedJob?.id === j.id }" @click="inspectJob(j)">
                <td>{{ j.id }}</td>
                <td>{{ j.sourceName }}</td>
                <td>{{ j.triggerType }}</td>
                <td><span class="pill">{{ j.status }}</span></td>
                <td>{{ j.durationMs }}ms</td>
                <td>{{ j.fetchedPages }} / {{ j.skipped304 }}</td>
                <td>{{ j.newArticles }} / {{ j.mergedDuplicates }} / {{ j.skippedExisting }}</td>
                <td>{{ j.healthScore }}%</td>
                <td class="sum-cell">{{ j.summary }}</td>
              </tr>
            </tbody>
          </table>
        </div>

        <!-- 单次采集任务逐步审计轨迹下钻面板 -->
        <div v-if="selectedJob" class="job-drill">
          <div class="drill-head">
            <strong>任务 #{{ selectedJob.id }}（{{ selectedJob.sourceName }}）明细审计轨迹</strong>
            <button class="btn" @click="selectedJob = null">✕ 收起</button>
          </div>
          <div v-if="jobLogsLoading" class="muted-xs">加载任务日志中...</div>
          <div v-else-if="!selectedJobLogs.length" class="muted-xs">该任务无额外明细日志。</div>
          <div v-else class="drill-logs mono">
            <div v-for="lg in selectedJobLogs" :key="lg.id" class="log-line">
              <span class="muted-xs">{{ fmtTime(lg.createdAt) }}</span>
              <span :class="'lv-' + lg.level">{{ lg.level }}</span>
              <span>[{{ lg.stage }}] {{ lg.message }}</span>
            </div>
          </div>
        </div>
      </section>
    </div>

    <AppFooter />
  </div>
</template>

<style scoped>
/* 页面外框与通用辅助文本 */
.console-shell {
  min-height: 100vh;
  padding: 20px 24px 40px;
  max-width: 1320px;
  margin: 0 auto;
}
.muted-sm { font-size: 13px; color: var(--muted); }
.muted-xs { font-size: 12px; color: var(--muted); }

/* 管理员 RBAC 登录门禁卡片 */
.login-wrap {
  min-height: 82vh;
  display: grid;
  place-items: center;
}
.login-card {
  width: min(460px, 100%);
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 24px;
  display: grid;
  gap: 14px;
}
.login-top {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 10px;
}
.login-title {
  margin: 6px 0 0;
  font-size: 22px;
}
.login-form {
  display: grid;
  gap: 12px;
}
.login-form label {
  display: grid;
  gap: 6px;
  font-size: 13px;
}
.login-form input {
  padding: 9px 12px;
  border: 1px solid var(--border);
  background: var(--bg);
  border-radius: var(--radius);
  font-size: 14px;
}
.demo-hint {
  font-size: 12px;
  color: var(--muted);
  padding-top: 8px;
  border-top: 1px solid var(--border);
}

/* 控制台顶栏与状态横幅 */
.console-main {
  display: grid;
  gap: 18px;
}
.con-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border);
}
.con-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.con-title {
  margin: 0;
  font-size: 22px;
}
.con-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.banner {
  padding: 10px 14px;
  border-radius: var(--radius);
  font-size: 13px;
}
.banner-ok {
  background: var(--accent-bg);
  color: var(--accent-text);
}
.banner-err {
  background: #FEE2E2;
  color: #991B1B;
}

/* 核心 KPI 四列指标条 */
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}
.kpi-card {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 16px;
}
.kpi-val {
  font-size: 28px;
  font-weight: 700;
  margin: 4px 0;
}
.kpi-sub {
  font-size: 12px;
  color: var(--accent);
}
.inline-link {
  border: none;
  background: transparent;
  color: var(--accent);
  text-decoration: underline;
  padding: 0;
  font-size: 12px;
}

/* 双栏面板、数据源列表与 SSE 实时终端 */
.mid-grid {
  display: grid;
  grid-template-columns: 6fr 6fr;
  gap: 16px;
}
.panel {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 16px;
  display: grid;
  gap: 14px;
}
.panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 14px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border);
}
.src-list {
  display: grid;
  gap: 10px;
  max-height: 430px;
  overflow-y: auto;
}
.src-item {
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 10px 12px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.src-name-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}
.src-btns {
  display: flex;
  gap: 6px;
}
.sse-terminal {
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 12px;
  height: 430px;
  overflow-y: auto;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 7px;
}
.log-line {
  display: flex;
  align-items: baseline;
  gap: 8px;
  line-height: 1.5;
  word-break: break-word;
}
.log-line > span:first-child {
  white-space: nowrap;
  flex-shrink: 0;
  min-width: 62px;
}
.log-hist { opacity: 0.78; }
/* 日志级别语义色彩区分 */
.lv-OK { color: #059669; font-weight: 700; min-width: 44px; flex-shrink: 0; white-space: nowrap; }
.lv-INFO { color: var(--accent); font-weight: 700; min-width: 44px; flex-shrink: 0; white-space: nowrap; }
.lv-HTTP { color: #7C3AED; font-weight: 700; min-width: 44px; flex-shrink: 0; white-space: nowrap; }
.lv-WARN { color: #D97706; font-weight: 700; min-width: 44px; flex-shrink: 0; white-space: nowrap; }
.lv-ERROR { color: #DC2626; font-weight: 700; min-width: 44px; flex-shrink: 0; white-space: nowrap; }

/* 频道分布条形图、熔断器遥测与日志过滤 */
.bar-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 24px;
}
.bar-row {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr) 54px;
  align-items: center;
  gap: 10px;
  font-size: 12.5px;
}
.bar-name { font-weight: 500; }
.bar-track {
  height: 10px;
  background: var(--surface-alt);
  border-radius: 999px;
  overflow: hidden;
}
.bar-fill {
  height: 100%;
  background: var(--accent);
  border-radius: 999px;
  transition: width 0.3s ease;
}
.bar-val {
  text-align: right;
  font-size: 12px;
  color: var(--muted);
}
.cb-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px dotted var(--border);
  font-size: 11.5px;
}
.cb-reset-btn {
  margin-left: auto;
  padding: 4px 10px;
  font-size: 11.5px;
}
.log-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
}
.lv-pill {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  color: var(--muted);
  padding: 3px 8px;
  border-radius: 6px;
  font-size: 11px;
}
.lv-pill.active {
  background: var(--accent);
  border-color: var(--accent);
  color: #fff;
}

/* 在线安全诊断沙盒（SSRF / robots.txt / XSS） */
.preset-btns {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.diag-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
}
.diag-inputs {
  display: grid;
  gap: 10px;
}
.diag-field {
  display: grid;
  gap: 4px;
  font-size: 12px;
}
.diag-field input, .diag-field textarea {
  padding: 8px 10px;
  border: 1px solid var(--border);
  background: var(--bg);
  border-radius: var(--radius);
  font-size: 12px;
}
.diag-output {
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 12px;
  font-size: 12px;
  display: grid;
  gap: 10px;
  align-content: start;
}
.diag-res-row {
  display: grid;
  gap: 3px;
}
.mini-pre {
  margin: 4px 0 0;
  padding: 8px;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 6px;
  white-space: pre-wrap;
  word-break: break-all;
}

/* 数据表格、内联策略编辑器、任务下钻与合规矩阵 */
.table-wrap {
  overflow-x: auto;
}
.job-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.job-table th, .job-table td {
  text-align: left;
  padding: 8px 10px;
  border-bottom: 1px solid var(--border);
  white-space: nowrap;
}
.sum-cell {
  white-space: normal !important;
  min-width: 240px;
  font-family: var(--font-modern);
}
.job-row { cursor: pointer; }
.job-row:hover, .job-row.selected { background: var(--surface-alt); }
/* 内联限流策略编辑器 */
.src-editor {
  width: 100%;
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px dotted var(--border);
}
.src-editor label { display: grid; gap: 4px; }
.src-editor input {
  width: 110px;
  padding: 5px 8px;
  border: 1px solid var(--border);
  background: var(--surface);
  border-radius: var(--radius);
  font-size: 12px;
}
/* 任务逐步审计轨迹下钻面板 */
.job-drill {
  background: var(--surface-alt);
  border: 1px solid var(--border);
  border-left: 4px solid var(--accent);
  border-radius: var(--radius);
  padding: 12px 14px;
  display: grid;
  gap: 10px;
}
.drill-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
}
.drill-logs {
  max-height: 240px;
  overflow-y: auto;
  display: grid;
  gap: 6px;
  font-size: 12px;
}
/* 全源合规巡检结果矩阵 */
.audit-matrix {
  background: var(--surface-alt);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 12px 14px;
  display: grid;
  gap: 10px;
}
.audit-hd {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  font-size: 13px;
}

/* 响应式断点适配 */
@media (max-width: 1024px) {
  .kpi-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .mid-grid, .diag-grid { grid-template-columns: 1fr; }
}
@media (max-width: 720px) {
  .console-shell { padding: 14px 12px 36px; }
  .bar-grid { grid-template-columns: 1fr; }
}
</style>
