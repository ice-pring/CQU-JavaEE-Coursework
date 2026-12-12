<script setup>
/**
 * 校园数据洞察与透明归档视图（InsightsView）。
 * 消费 `/api/articles/analytics` 渲染趋势图表、热词云、学术日程及跨站去重，支持四格式导出与回写 `feedState` 联动检索。
 */
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { apiRequest, feedState } from './api.js'
import StyleSwitcher from './StyleSwitcher.vue'
import UserMenu from './UserMenu.vue'
import BrandMark from './BrandMark.vue'
import AppFooter from './AppFooter.vue'
import BackToTop from './BackToTop.vue'

const router = useRouter()

// 页面核心状态与导出参数
const loading = ref(true)
const error = ref('')
// /api/articles/analytics 完整聚合载荷
const data = ref(null)
const digestToast = ref('')
// SVG 趋势柱状图当前悬停或点击选中的数据点
const hoveredBar = ref(null)
// 开放数据导出面板选中的频道过滤项
const exportChannel = ref('全部')
const exportChannels = ['全部', '综合新闻', '科研动态', '教学科研', '学术预告', '通知公告', '校园生活']

/** 拼装 CSV / JSON / .ics / RSS 2.0 按频道导出链接 */
function exportHref(fmt) {
  const ch = encodeURIComponent(exportChannel.value || '全部')
  if (fmt === 'rss') return `/api/articles/rss.xml?channel=${ch}`
  return `/api/articles/export?format=${fmt}&channel=${ch}`
}

// 校园 Markdown 简报导出

/** 组装“今日重庆大学校园资讯简报” Markdown 文本 */
function buildCampusDigestMarkdown() {
  if (!data.value) return ''
  const today = new Date().toISOString().slice(0, 10)
  const topTerms = (data.value.hotTerms || []).slice(0, 8).map((t) => `#${t.term}(${t.count})`).join(' · ')
  const lines = [
    `# CQU Pulse · 重庆大学校园资讯简报（${today}）`,
    '',
    `- **全库校内新闻**：${data.value.totalArticles} 篇（覆盖 ${Object.keys(data.value.channelCounts || {}).length} 个公开频道）`,
    `- **官网 / 新闻网跨站去重合并**：${data.value.totalMergedDuplicates} 篇`,
    `- **近期校园高频热词（SmartCN）**：${topTerms || '暂无'}`,
    '',
    '## 近期学术讲座与校园日程',
    '',
  ]
  for (const ev of (data.value.upcomingEvents || []).slice(0, 6)) {
    lines.push(`- **${ev.title}**（${ev.eventTimeText || shortDate(ev.publishedAt)}${ev.eventLocation ? ' · ' + ev.eventLocation : ''}）`)
  }
  if ((data.value.mergedCases || []).length) {
    lines.push('', '## 跨站热报要闻（多源同报归并）', '')
    for (const mc of data.value.mergedCases.slice(0, 5)) {
      lines.push(`- ${mc.title}（${mc.primarySource} + ${mc.aliasSource}）`)
    }
  }
  return lines.join('\n')
}

/** 剪贴板写入失败时降级为 .md 文件下载 */
async function copyCampusDigest() {
  const md = buildCampusDigestMarkdown()
  if (!md) return
  try {
    await navigator.clipboard.writeText(md)
    digestToast.value = '已复制今日校园 Markdown 简报至剪贴板'
  } catch {
    const blob = new Blob([md], { type: 'text/markdown;charset=utf-8' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `CQUPulse-校园简报-${new Date().toISOString().slice(0, 10)}.md`
    link.click()
    URL.revokeObjectURL(url)
    digestToast.value = '已下载今日校园 Markdown 简报'
  }
  setTimeout(() => { digestToast.value = '' }, 2600)
}

/** 拉取全库 H2 聚合统计与 Lucene SmartCN 分词热词 */
async function load() {
  loading.value = true
  error.value = ''
  try {
    data.value = await apiRequest('/api/articles/analytics')
  } catch (e) {
    error.value = e.message || '加载洞察数据失败'
  } finally {
    loading.value = false
  }
}

// 图表与词云派生计算

// 日发文量峰值（下限 1，避免 SVG 柱高归一化除零）
const maxDaily = computed(() => {
  const list = data.value?.dailySeries || []
  return Math.max(1, ...list.map((d) => d.count))
})

// 频道分布与保留一位小数的占比
const channelEntries = computed(() => {
  const map = data.value?.channelCounts || {}
  const entries = Object.entries(map)
  const total = Math.max(1, entries.reduce((acc, [, v]) => acc + Number(v || 0), 0))
  return entries.map(([name, count]) => ({
    name,
    count: Number(count || 0),
    pct: Math.round((Number(count || 0) * 1000) / total) / 10,
  }))
})

// SmartCN 热词峰值（词云字号归一化基准）
const maxHot = computed(() => {
  const terms = data.value?.hotTerms || []
  return Math.max(1, ...terms.map((t) => t.count))
})

// 学院发稿榜峰值（横向进度条宽度归一化基准）
const maxCollegeCount = computed(() => {
  const list = data.value?.collegeRanking || []
  return Math.max(1, ...list.map((c) => Number(c.count || 0)))
})

// 按词频线性映射为 12px ~ 23px 字号
function termSize(count) {
  const ratio = count / maxHot.value
  return Math.round(12 + ratio * 11) + 'px'
}

// 下钻联动（回写全局 feedState）

/** 携带检索词重置频道与页码并跳转主页 */
function searchTerm(term) {
  feedState.query = term
  feedState.channel = '全部'
  feedState.page = 1
  router.push('/')
}

/** 按频道筛选并跳转主页 */
function filterChannel(ch) {
  feedState.channel = ch
  feedState.query = ''
  feedState.page = 1
  router.push('/')
}

function shortDate(dt) {
  return dt ? String(dt).slice(0, 10) : ''
}

// 交互式校园日程月历引擎
// 视图模式：'timeline'（时间轴）| 'calendar'（月历网格）
const scheduleMode = ref('timeline')
const calYear = ref(new Date().getFullYear())
// JS Date 月份索引：0 表示 1 月，11 表示 12 月
const calMonth = ref(new Date().getMonth())
const selectedDate = ref('')

// 按 YYYY-MM-DD 归类日程（优先采用 eventStartAt，缺失回退发布日期）
const eventMapByDate = computed(() => {
  const map = {}
  for (const ev of (data.value?.upcomingEvents || [])) {
    const d = shortDate(ev.eventStartAt || ev.publishedAt)
    if (!d) continue
    if (!map[d]) map[d] = []
    map[d].push(ev)
  }
  return map
})

// 生成 7 列月历网格：按本月 1 日星期几补齐前置空格并挂载当日日程数
const calendarCells = computed(() => {
  const y = calYear.value
  const m = calMonth.value
  const firstDow = new Date(y, m, 1).getDay()
  const daysInMonth = new Date(y, m + 1, 0).getDate()
  const cells = []
  for (let i = 0; i < firstDow; i++) cells.push({ empty: true, key: `e-${i}` })
  for (let d = 1; d <= daysInMonth; d++) {
    const iso = `${y}-${String(m + 1).padStart(2, '0')}-${String(d).padStart(2, '0')}`
    const evs = eventMapByDate.value[iso] || []
    cells.push({ empty: false, key: iso, day: d, iso, count: evs.length })
  }
  return cells
})

// 当前月历选中日期对应的日程列表
const selectedDayEvents = computed(() => {
  if (!selectedDate.value) return []
  return eventMapByDate.value[selectedDate.value] || []
})

// 切换上/下月（利用 Date 构造自动处理跨年进退位）
function shiftMonth(delta) {
  const dt = new Date(calYear.value, calMonth.value + delta, 1)
  calYear.value = dt.getFullYear()
  calMonth.value = dt.getMonth()
}

// 数据就绪后默认定位至最近有日程的月份，避免切换到月历看到空白
function initCalendarMonth() {
  const dates = Object.keys(eventMapByDate.value).sort().reverse()
  if (dates.length) {
    const [y, m] = dates[0].split('-').map(Number)
    calYear.value = y
    calMonth.value = m - 1
    selectedDate.value = dates[0]
  }
}

// 加载数据后初始化月历至最近有日程的月份
onMounted(async () => {
  await load()
  initCalendarMonth()
})
</script>

<template>
  <div class="ins-shell">
    <!-- 顶部品牌导航栏：简报一键复制 / 外观切换 / 返回主页 / 用户身份菜单 -->
    <header class="ins-header">
      <div class="ins-brand" @click="router.push('/')">
        <BrandMark :size="34" />
        <div>
          <h1 class="title-font ins-title">校园脉动 · 数据洞察与透明归档</h1>
          <div class="muted-xs">基于实时 H2 校内新闻库与 Lucene SmartCN 分词聚合分析</div>
        </div>
      </div>
      <div class="ins-actions">
        <button v-if="data" class="btn btn-secondary" @click="copyCampusDigest">📋 复制校园简报</button>
        <StyleSwitcher />
        <button class="btn" @click="router.push('/')">← 返回新闻主页</button>
        <UserMenu />
      </div>
    </header>
    <div v-if="digestToast" class="ins-toast">{{ digestToast }}</div>

    <!-- 加载态骨架屏与异常兜底提示 -->
    <div v-if="loading" class="ins-skeletons">
      <div class="skel-card" v-for="i in 4" :key="i"></div>
    </div>
    <div v-else-if="error" class="status-err" style="padding:36px;text-align:center">{{ error }}</div>

    <main v-else-if="data" class="ins-body">
      <!-- 第 1 行：核心 KPI 概览 + Strategy 四格式按频道开放数据导出（CSV / JSON / .ics / RSS 2.0） -->
      <section class="ins-kpi-grid">
        <div class="ins-kpi">
          <div class="muted-xs">全库校内资讯</div>
          <div class="kpi-num mono">{{ data.totalArticles }}</div>
          <div class="kpi-sub">覆盖 {{ channelEntries.length }} 个校内公开频道</div>
        </div>
        <div class="ins-kpi">
          <div class="muted-xs">跨站指纹归并</div>
          <div class="kpi-num mono">{{ data.totalMergedDuplicates }}</div>
          <div class="kpi-sub">官网与新闻网同报自动去重</div>
        </div>
        <div class="ins-kpi">
          <div class="muted-xs">结构化日程 / 讲座</div>
          <div class="kpi-num mono">{{ data.upcomingEvents.length }}</div>
          <div class="kpi-sub">
            <a href="/api/articles/events.ics" class="ins-link">📅 一键导出全部 .ics 日历合集</a>
          </div>
        </div>
        <div class="ins-kpi">
          <div class="exp-head-row">
            <span class="muted-xs">开放数据按频道导出</span>
            <select v-model="exportChannel" class="exp-select" aria-label="选择导出频道">
              <option v-for="ch in exportChannels" :key="ch" :value="ch">{{ ch }}</option>
            </select>
          </div>
          <div class="export-btns">
            <a :href="exportHref('csv')" class="btn btn-primary">CSV</a>
            <a :href="exportHref('json')" class="btn">JSON</a>
            <a :href="exportHref('ics')" class="btn">.ics</a>
            <a :href="exportHref('rss')" target="_blank" rel="noopener" class="btn">RSS 2.0</a>
          </div>
          <div class="kpi-sub">Strategy 四格式策略引擎 · UTF-8 BOM + 公式注入防护</div>
        </div>
      </section>

      <!-- 第 2 行：近期日发文量 SVG 矢量柱状图 + 官网/新闻网异构双站对比与频道占比 -->
      <section class="ins-two-col">
        <!-- 左栏：纯 SVG 响应式矢量柱状图（按 maxDaily 动态归一化柱高，支持悬停/点击交互） -->
        <div class="ins-panel">
          <div class="ins-panel-head">
            <strong>近期活跃日发文量趋势（SVG 矢量图）</strong>
            <span v-if="hoveredBar" class="pill mono">{{ hoveredBar.date }} · 当日发文 {{ hoveredBar.count }} 篇</span>
            <span v-else class="muted-xs mono">悬停柱条查看详情 · 最近 {{ data.dailySeries.length }} 天</span>
          </div>
          <div v-if="!data.dailySeries.length" class="muted-xs">暂无趋势数据</div>
          <div v-else class="svg-chart-wrap">
            <svg class="trend-svg" :viewBox="`0 0 ${Math.max(420, data.dailySeries.length * 42)} 195`" preserveAspectRatio="xMidYMid meet">
              <line x1="20" y1="155" :x2="Math.max(400, data.dailySeries.length * 42 - 12)" y2="155" stroke="var(--border)" stroke-width="1" />
              <g
                v-for="(pt, idx) in data.dailySeries"
                :key="pt.date"
                class="svg-bar-grp"
                @mouseenter="hoveredBar = pt"
                @mouseleave="hoveredBar = null"
                @click="hoveredBar = pt"
              >
                <!-- 柱高按 pt.count / maxDaily 归一化至 [8, 118]px 区间 -->
                <rect
                  :x="26 + idx * 40"
                  :y="155 - Math.max(8, Math.round((pt.count / maxDaily) * 118))"
                  width="24"
                  :height="Math.max(8, Math.round((pt.count / maxDaily) * 118))"
                  rx="4"
                  fill="var(--accent)"
                  :fill-opacity="hoveredBar?.date === pt.date ? '1' : '0.82'"
                />
                <text
                  :x="38 + idx * 40"
                  :y="149 - Math.max(8, Math.round((pt.count / maxDaily) * 118))"
                  text-anchor="middle"
                  font-size="11"
                  fill="var(--text)"
                  class="mono"
                >{{ pt.count }}</text>
                <text
                  :x="38 + idx * 40"
                  y="174"
                  text-anchor="middle"
                  font-size="10"
                  fill="var(--muted)"
                  class="mono"
                >{{ pt.date.slice(5) }}</text>
              </g>
            </svg>
          </div>
        </div>

        <!-- 右栏：异构双站（重庆大学官网 vs 新闻网）发文密度对比与可点击下钻的频道占比条 -->
        <div class="ins-panel">
          <div class="ins-panel-head">
            <strong>异构双站与频道分布</strong>
            <span class="muted-xs">点击频道直达筛选</span>
          </div>
          <div class="site-cards">
            <div v-for="sc in data.siteComparison" :key="sc.site" class="site-card">
              <div class="site-card-title">{{ sc.site }}</div>
              <div class="site-card-metrics mono">
                <span><strong>{{ sc.articles }}</strong> 篇</span>
                <span>篇均 <strong>{{ sc.avgWords }}</strong> 字</span>
                <span>配图 <strong>{{ sc.inlineImages }}</strong> 张</span>
              </div>
            </div>
          </div>
          <div class="ch-bars">
            <button v-for="ch in channelEntries" :key="ch.name" class="ch-bar-row" @click="filterChannel(ch.name)">
              <span class="ch-name">{{ ch.name }}</span>
              <span class="ch-track"><span class="ch-fill" :style="{ width: ch.pct + '%' }"></span></span>
              <span class="ch-val mono">{{ ch.count }} ({{ ch.pct }}%)</span>
            </button>
          </div>
        </div>
      </section>

      <!-- 第 3 行：重大学院/部处发稿活跃榜 + 多校区资讯与活动分布（点击单位/校区直接下钻全文检索） -->
      <section v-if="(data.collegeRanking && data.collegeRanking.length) || (data.campusDistribution && data.campusDistribution.length)" class="ins-two-col">
        <div class="ins-panel">
          <div class="ins-panel-head">
            <strong>重大学院 / 部处发稿活跃榜（实体抽取）</strong>
            <span class="muted-xs">点击单位检索相关报道</span>
          </div>
          <div v-if="!data.collegeRanking?.length" class="muted-xs">暂无学院统计数据</div>
          <div v-else class="ch-bars">
            <button v-for="col in data.collegeRanking" :key="col.name" class="ch-bar-row col-bar-row" @click="searchTerm(col.name)">
              <span class="ch-name col-name" :title="col.name">{{ col.name }}</span>
              <span class="ch-track"><span class="ch-fill" :style="{ width: Math.round((col.count / maxCollegeCount) * 100) + '%' }"></span></span>
              <span class="ch-val mono">{{ col.count }} 篇</span>
            </button>
          </div>
        </div>

        <div class="ins-panel">
          <div class="ins-panel-head">
            <strong>重庆大学多校区资讯与活动分布</strong>
            <span class="muted-xs">点击校区筛选校内动态</span>
          </div>
          <div v-if="!data.campusDistribution?.length" class="muted-xs">暂无校区实体分布数据</div>
          <div v-else class="campus-grid">
            <button v-for="cp in data.campusDistribution" :key="cp.campus" class="campus-card" @click="searchTerm(cp.campus)">
              <div class="campus-name">{{ cp.campus }}</div>
              <div class="campus-nums mono">
                <strong>{{ cp.articles }}</strong> 篇提及
                <span v-if="cp.events > 0" class="pill pill-secondary">含 {{ cp.events }} 场讲座</span>
              </div>
            </button>
          </div>
        </div>
      </section>

      <!-- 第 4 行：Lucene SmartCN 校园高频热词云 + 可切换时间轴/月历的校园学术讲座日程 -->
      <section class="ins-two-col">
        <!-- 左栏：按词频加权字号的交互式热词云 -->
        <div class="ins-panel">
          <div class="ins-panel-head">
            <strong>SmartCN 校园高频热词云（Top {{ data.hotTerms.length }}）</strong>
            <span class="muted-xs">点击任意热词直接全文检索</span>
          </div>
          <div class="word-cloud">
            <button
              v-for="(ht, idx) in data.hotTerms"
              :key="ht.term"
              class="cloud-tag"
              :class="{ 'cloud-top': idx < 4 }"
              :style="{ fontSize: termSize(ht.count) }"
              @click="searchTerm(ht.term)"
            >
              #{{ ht.term }}<sup class="mono">{{ ht.count }}</sup>
            </button>
          </div>
        </div>

        <!-- 右栏：学术讲座日程（支持时间轴 / 月历网格双视图切换与单场/批量 .ics 日历导出） -->
        <div class="ins-panel">
          <div class="ins-panel-head">
            <strong>近期学术讲座与校园日程</strong>
            <div class="cal-head-actions">
              <div class="cal-mode-seg">
                <button :class="{ active: scheduleMode === 'timeline' }" @click="scheduleMode = 'timeline'">时间轴</button>
                <button :class="{ active: scheduleMode === 'calendar' }" @click="scheduleMode = 'calendar'">月历视图</button>
              </div>
              <a href="/api/articles/events.ics" class="btn btn-secondary">📅 批量 .ics</a>
            </div>
          </div>

          <!-- 时间轴视图 -->
          <div v-if="scheduleMode === 'timeline'" class="timeline">
            <div v-for="ev in data.upcomingEvents.slice(0, 7)" :key="ev.id" class="tl-item">
              <div class="tl-dot"></div>
              <div class="tl-content" @click="router.push(`/articles/${ev.id}`)">
                <div class="tl-meta mono">
                  <span>{{ ev.eventTimeText || shortDate(ev.publishedAt) }}</span>
                  <span v-if="ev.eventSpeaker">· {{ ev.eventSpeaker }}</span>
                </div>
                <div class="tl-title">{{ ev.title }}</div>
                <div v-if="ev.eventLocation" class="muted-xs">📍 {{ ev.eventLocation }}</div>
              </div>
              <a class="btn mono tl-ics" :href="`/api/articles/${ev.id}/ics`" title="导出单场日历">.ics</a>
            </div>
          </div>

          <!-- 交互式月历网格与当日日程明细 -->
          <div v-else class="cal-wrap">
            <div class="cal-nav">
              <button class="btn" @click="shiftMonth(-1)">◀</button>
              <strong class="mono">{{ calYear }} 年 {{ String(calMonth + 1).padStart(2, '0') }} 月</strong>
              <button class="btn" @click="shiftMonth(1)">▶</button>
            </div>
            <div class="cal-grid">
              <div v-for="w in ['日', '一', '二', '三', '四', '五', '六']" :key="w" class="cal-dow">{{ w }}</div>
              <template v-for="c in calendarCells" :key="c.key">
                <div v-if="c.empty" class="cal-cell empty"></div>
                <button
                  v-else
                  class="cal-cell mono"
                  :class="{ 'has-ev': c.count > 0, active: selectedDate === c.iso }"
                  @click="selectedDate = c.iso"
                >
                  <span>{{ c.day }}</span>
                  <span v-if="c.count > 0" class="cal-dot">{{ c.count }}</span>
                </button>
              </template>
            </div>
            <div class="cal-day-box">
              <div class="muted-xs mono" style="margin-bottom:6px">
                {{ selectedDate || '点击带圆点日期查看当日校内日程' }}
                <span v-if="selectedDayEvents.length"> · 共 {{ selectedDayEvents.length }} 场</span>
              </div>
              <div v-if="!selectedDayEvents.length" class="muted-xs">该日暂无已抽取的校内讲座或日程。</div>
              <div v-else class="cal-day-list">
                <div v-for="ev in selectedDayEvents" :key="ev.id" class="cal-ev-row">
                  <div class="tl-content" @click="router.push(`/articles/${ev.id}`)">
                    <div class="tl-title">{{ ev.title }}</div>
                    <div class="muted-xs">{{ ev.eventTimeText }} {{ ev.eventLocation ? '· 📍 ' + ev.eventLocation : '' }}</div>
                  </div>
                  <a class="btn mono tl-ics" :href="`/api/articles/${ev.id}/ics`">.ics</a>
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      <!-- 第 5 行：跨站 SimHash 去重合并透明展板（固定最大高度支持框内滚动） -->
      <section class="ins-panel">
        <div class="ins-panel-head">
          <strong>跨站去重合并透明展板（共 {{ data.mergedCases.length }} 条）</strong>
          <span class="muted-xs">展示官网与新闻网同报要闻的自动归并依据 · 支持框内滚动</span>
        </div>
        <div v-if="!data.mergedCases.length" class="muted-xs">暂无跨站合并案例。</div>
        <div v-else class="merge-list">
          <div v-for="(mc, idx) in data.mergedCases" :key="mc.articleId + '-' + idx" class="merge-row">
            <div class="merge-top">
              <button class="merge-title" @click="router.push(`/articles/${mc.articleId}`)">{{ mc.title }}</button>
              <span class="pill">{{ mc.matchReasonLabel || mc.matchReason }}</span>
              <span v-if="mc.simhashHex" class="pill pill-muted mono" title="64 位 SimHash 语义指纹">SimHash {{ mc.simhashHex }}</span>
              <span class="mono muted-xs">{{ shortDate(mc.publishedAt) }}</span>
            </div>
            <div class="merge-urls mono muted-xs">
              <div>[主源 · {{ mc.primarySource }}] {{ mc.primaryUrl }}</div>
              <div>[合并 · {{ mc.aliasSource }}] {{ mc.aliasUrl }}</div>
            </div>
          </div>
        </div>
      </section>
    </main>

    <AppFooter />
    <BackToTop />
  </div>
</template>

<style scoped>
/* 页面外框、顶栏与轻提示 */
.ins-shell {
  min-height: 100vh;
  max-width: 1280px;
  margin: 0 auto;
  padding: 20px 24px 52px;
}
.muted-xs { font-size: 12px; color: var(--muted); }
.ins-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding-bottom: 16px;
  margin-bottom: 20px;
  border-bottom: 1px solid var(--border);
}
.ins-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: pointer;
}
.ins-title { margin: 0; font-size: 22px; }
.ins-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.ins-toast {
  margin: -10px 0 14px;
  padding: 9px 14px;
  border-radius: var(--radius);
  background: var(--accent-bg);
  color: var(--accent-text);
  font-size: 13px;
  font-weight: 500;
}

/* 骨架屏加载动画 */
.ins-skeletons {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
}
.skel-card {
  height: 110px;
  border-radius: var(--radius);
  background: var(--surface-alt);
  animation: pulse 1.4s ease-in-out infinite;
}
@keyframes pulse { 0%, 100% { opacity: 0.6; } 50% { opacity: 1; } }

/* KPI 卡片与四格式导出工具区 */
.ins-body { display: grid; gap: 18px; }
.ins-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}
.ins-kpi {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 16px;
  display: grid;
  gap: 6px;
}
.kpi-num { font-size: 30px; font-weight: 800; line-height: 1.1; }
.kpi-sub { font-size: 12px; color: var(--muted); }
.ins-link { color: var(--accent); font-weight: 600; text-decoration: underline; }
.export-btns { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 0; }
.exp-head-row { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.exp-select {
  border: 1px solid var(--border);
  background: var(--bg);
  color: var(--text);
  border-radius: 6px;
  padding: 2px 6px;
  font-size: 11.5px;
}
.svg-bar-grp { cursor: pointer; }

/* 双栏容器、SVG 趋势图与双站指标 */
.ins-two-col {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
}
.ins-panel {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 18px;
  display: grid;
  gap: 14px;
  align-content: start;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
}
.ins-panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border);
  font-size: 14px;
}
.svg-chart-wrap { max-width: 100%; overflow-x: auto; }
.trend-svg { width: 100%; min-width: 0; height: auto; display: block; }

.site-cards {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}
.site-card {
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 12px;
}
.site-card-title { font-size: 13px; font-weight: 700; margin-bottom: 6px; }
.site-card-metrics { display: flex; flex-wrap: wrap; gap: 10px; font-size: 12px; color: var(--muted); }
.site-card-metrics strong { color: var(--text); }

/* 频道分布条、学院活跃榜与多校区卡片 */
.ch-bars { display: grid; gap: 8px; }
.ch-bar-row {
  border: none;
  background: transparent;
  padding: 3px 0;
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr) 92px;
  align-items: center;
  gap: 10px;
  text-align: left;
  font-size: 12.5px;
}
.ch-bar-row:hover .ch-name { color: var(--accent); }
.ch-track { height: 9px; border-radius: 999px; background: var(--surface-alt); overflow: hidden; display: block; }
.ch-fill { height: 100%; background: var(--accent); border-radius: 999px; display: block; }
.ch-val { text-align: right; font-size: 12px; color: var(--muted); }
.col-bar-row { grid-template-columns: 112px minmax(0, 1fr) 54px; }
.col-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.campus-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}
.campus-card {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 12px 14px;
  text-align: left;
  display: grid;
  gap: 6px;
  transition: border-color 0.14s ease, transform 0.14s ease;
}
.campus-card:hover {
  border-color: var(--accent);
  transform: translateY(-1px);
}
.campus-name { font-size: 14px; font-weight: 700; color: var(--text); }
.campus-nums { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; font-size: 12px; color: var(--muted); }
.campus-nums strong { font-size: 18px; color: var(--accent); }

/* SmartCN 热词云 */
.word-cloud {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 10px 14px;
  padding: 8px 4px;
}
.cloud-tag {
  border: none;
  background: var(--surface-alt);
  color: var(--text);
  padding: 5px 12px;
  border-radius: 999px;
  font-weight: 500;
  transition: transform 0.14s ease, background 0.14s ease;
}
.cloud-tag:hover {
  transform: translateY(-2px);
  background: var(--accent);
  color: #fff;
}
.cloud-top {
  background: var(--accent-bg);
  color: var(--accent-text);
  font-weight: 700;
}
.cloud-tag sup { font-size: 10px; margin-left: 3px; opacity: 0.78; }

/* 学术讲座时间轴与交互式月历 */
.timeline {
  display: grid;
  gap: 12px;
  border-left: 2px solid var(--border);
  margin-left: 8px;
  padding-left: 16px;
}
.tl-item {
  position: relative;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.tl-dot {
  position: absolute;
  left: -22px;
  top: 6px;
  width: 10px;
  height: 10px;
  border-radius: 999px;
  background: var(--accent);
  border: 2px solid var(--surface);
}
.tl-content { cursor: pointer; flex: 1; }
.tl-meta { font-size: 11.5px; color: var(--accent); font-weight: 600; }
.tl-title { font-size: 13.5px; font-weight: 600; margin: 2px 0; }
.tl-content:hover .tl-title { text-decoration: underline; }
.tl-ics { padding: 4px 9px; font-size: 11.5px; flex-shrink: 0; }

/* 月历模式切换与 7 列星期网格 */
.cal-head-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.cal-mode-seg {
  display: inline-flex;
  background: var(--surface-alt);
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 2px;
}
.cal-mode-seg button {
  border: none;
  background: transparent;
  color: var(--muted);
  padding: 4px 9px;
  font-size: 12px;
  border-radius: 6px;
}
.cal-mode-seg button.active { background: var(--accent); color: #fff; font-weight: 600; }
.cal-wrap { display: grid; gap: 10px; }
.cal-nav { display: flex; align-items: center; justify-content: space-between; font-size: 13px; }
.cal-grid { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); gap: 4px; }
.cal-dow { text-align: center; font-size: 11px; color: var(--muted); padding: 4px 0; font-weight: 600; }
.cal-cell {
  border: 1px solid transparent;
  background: var(--surface-alt);
  border-radius: 7px;
  padding: 6px 2px;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 2px;
  min-height: 42px;
}
.cal-cell.empty { background: transparent; pointer-events: none; }
.cal-cell.has-ev { border-color: var(--accent); background: var(--accent-bg); color: var(--accent-text); font-weight: 700; }
.cal-cell.active { background: var(--accent); color: #fff; }
.cal-cell.active .cal-dot { background: #fff; color: var(--accent); }
.cal-dot {
  font-size: 10px;
  line-height: 1;
  padding: 1px 5px;
  border-radius: 999px;
  background: var(--accent);
  color: #fff;
}
.cal-day-box {
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 10px 12px;
}
.cal-day-list { display: grid; gap: 8px; }
.cal-ev-row { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; }

/* 跨站 SimHash 去重透明滚动展板 */
.merge-list {
  display: grid;
  gap: 10px;
  max-height: 360px;
  overflow-y: auto;
  padding-right: 4px;
}
.merge-row {
  background: var(--surface-alt);
  border-radius: var(--radius);
  padding: 12px 14px;
  display: grid;
  gap: 6px;
}
.merge-top { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.merge-title {
  border: none;
  background: transparent;
  padding: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--text);
  text-align: left;
}
.merge-title:hover { color: var(--accent); text-decoration: underline; }
.merge-urls { display: grid; gap: 2px; word-break: break-all; }

/* 响应式断点适配 */
@media (max-width: 960px) {
  .ins-kpi-grid { grid-template-columns: repeat(2, 1fr); }
  .ins-two-col { grid-template-columns: 1fr; }
}
@media (max-width: 600px) {
  .ins-shell { padding: 14px; }
  .ins-kpi-grid, .site-cards { grid-template-columns: 1fr; }
}
</style>
