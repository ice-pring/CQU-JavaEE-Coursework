<script setup>
/**
 * CQU Pulse 校园资讯流主页：以同源数据渲染多皮肤信息架构视图，协调筛选/URL 同步、SWR 缓存与滚动恢复。
 * RBAC 约束：访客态收藏按浏览器标识归属，空态“爬虫控制台”入口仅对 ADMIN 角色可见。
 */
import { ref, computed, watch, nextTick, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { apiRequest, authState, uiPrefs, setSkin, feedState, setPageSize, resetFeedFilters, isArticleRead } from './api.js'
import StyleSwitcher from './StyleSwitcher.vue'
import UserMenu from './UserMenu.vue'
import PaginationBar from './PaginationBar.vue'
import BrandMark from './BrandMark.vue'
import AppFooter from './AppFooter.vue'
import BackToTop from './BackToTop.vue'

const route = useRoute()
const router = useRouter()

const channels = ['全部', '综合新闻', '科研动态', '教学科研', '学术预告', '通知公告', '校园生活']

// 列表与侧栏状态（优先复用 feedState 缓存避免从详情页返回时首帧闪烁）
const loading = ref(false)
const error = ref('')
const feed = ref(feedState.cachedFeed || { items: [], terms: [], total: 0, page: 1, size: 10, totalPages: 1 })
const highlights = ref(feedState.cachedHighlights || {
  hotTerms: [],
  upcomingEvents: [],
  channelCounts: {},
  totalArticles: 0,
  totalMergedAliases: 0,
  totalAttachments: 0,
  totalCachedImages: 0,
})
const sources = ref(feedState.cachedSources || [])

// 无封面图或加载失败时的兜底渐变色
const gradients = [
  'linear-gradient(135deg, #0D3B66 0%, #1D6FA5 55%, #38A3A5 100%)',
  'linear-gradient(135deg, #1E3A5F 0%, #4A6FA5 60%, #7B8CDE 100%)',
  'linear-gradient(135deg, #7C2D12 0%, #B45309 65%, #D97706 100%)',
  'linear-gradient(135deg, #0F4C5C 0%, #1F7A8C 100%)',
  'linear-gradient(135deg, #166534 0%, #15803D 60%, #22C55E 100%)',
  'linear-gradient(135deg, #312E81 0%, #4F46E5 100%)',
]

function cardGradient(idx) {
  return gradients[idx % gradients.length]
}

const sortOptions = [
  { value: 'latest', label: '最新发布' },
  { value: 'relevance', label: '相关度优先' },
  { value: 'event', label: '近期日程优先' },
  { value: 'merged', label: '跨站热报优先' },
  { value: 'oldest', label: '最早发布' },
]

const hostOptions = [
  { value: 'ALL', label: '全部来源' },
  { value: 'www.cqu.edu.cn', label: '重大官网' },
  { value: 'news.cqu.edu.cn', label: '重大新闻网' },
]

// 记录封面加载失败的文章 ID，回退为渐变占位版面
const brokenCovers = ref(new Set())

// 不可变替换 Set 以触发 Vue 响应式更新
function markBrokenCover(id) {
  const next = new Set(brokenCovers.value)
  next.add(id)
  brokenCovers.value = next
}

function hasUsableCover(item) {
  return Boolean(item?.coverImageUrl) && !brokenCovers.value.has(item.id)
}

// 筛选态、跳转与滚动恢复

const hasActiveFilters = computed(() =>
  Boolean(feedState.query.trim())
  || feedState.channel !== '全部'
  || feedState.host !== 'ALL'
  || feedState.sort !== 'latest'
  || feedState.onlyEvents
  || feedState.onlyAttachments
  || feedState.onlyBookmarked
)

function clearAllFilters() {
  resetFeedFilters()
  loadArticles()
}

/** 进入文章详情前记录 scrollY 与恢复标志，供返回首页时配合路由 scrollBehavior 还原位置。 */
function openArticle(id) {
  feedState.scrollY = window.scrollY || document.documentElement.scrollTop || 0
  feedState.restoreScroll = true
  router.push(`/articles/${id}`)
}

/** 返回首页后还原离开前的滚动偏移：nextTick 后双帧 rAF 定位，次帧校验误差 > 8px 时补偿异步重排。 */
async function restoreSavedScroll() {
  if (!feedState.restoreScroll) return
  const targetY = feedState.scrollY || 0
  feedState.restoreScroll = false
  await nextTick()
  if (targetY > 0) {
    requestAnimationFrame(() => {
      window.scrollTo({ top: targetY, behavior: 'instant' })
      requestAnimationFrame(() => {
        if (Math.abs(window.scrollY - targetY) > 8) {
          window.scrollTo({ top: targetY, behavior: 'instant' })
        }
      })
    })
  }
}

function chCount(ch) {
  if (ch === '全部') return highlights.value.totalArticles || 0
  return highlights.value.channelCounts?.[ch] || 0
}

// URL 查询参数双向同步

/** 仅在 URL 携带参数时水合筛选态，保留无参返回首页时的内存状态。 */
function hydrateFromRoute() {
  const q = route.query || {}
  if (typeof q.skin === 'string' && ['editorial', 'modern', 'compact'].includes(q.skin)) {
    setSkin(q.skin)
  }
  const hasAny = ['q', 'channel', 'host', 'sort', 'page', 'events', 'files', 'saved'].some((k) => q[k] !== undefined)
  if (!hasAny) return
  if (typeof q.q === 'string') feedState.query = q.q
  if (typeof q.channel === 'string' && channels.includes(q.channel)) feedState.channel = q.channel
  if (typeof q.host === 'string' && ['ALL', 'www.cqu.edu.cn', 'news.cqu.edu.cn'].includes(q.host)) feedState.host = q.host
  if (typeof q.sort === 'string' && sortOptions.some((s) => s.value === q.sort)) feedState.sort = q.sort
  if (q.page !== undefined) feedState.page = Math.max(1, Number(q.page) || 1)
  if (q.events !== undefined) feedState.onlyEvents = q.events === '1' || q.events === 'true'
  if (q.files !== undefined) feedState.onlyAttachments = q.files === '1' || q.files === 'true'
  if (q.saved !== undefined) feedState.onlyBookmarked = q.saved === '1' || q.saved === 'true'
}

/** 将非默认筛选条件写回地址栏（replace 避免污染浏览器历史栈）。 */
function syncRouteQuery() {
  const next = {}
  if (feedState.query.trim()) next.q = feedState.query.trim()
  if (feedState.channel !== '全部') next.channel = feedState.channel
  if (feedState.host !== 'ALL') next.host = feedState.host
  if (feedState.sort !== 'latest') next.sort = feedState.sort
  if (feedState.page > 1) next.page = String(feedState.page)
  if (feedState.onlyEvents) next.events = '1'
  if (feedState.onlyAttachments) next.files = '1'
  if (feedState.onlyBookmarked) next.saved = '1'
  const current = JSON.stringify(route.query || {})
  if (current !== JSON.stringify(next)) {
    router.replace({ path: '/', query: next }).catch(() => {})
  }
}

// 核心数据加载（SWR 缓存快显 + 冷启动重试）

/**
 * 加载分页资讯（SWR 缓存先行、后台静默刷新并更新详情页上下篇序列）；
 * 网络异常或收到 5xx 时每隔 1.5 秒重试，最多 4 次。
 */
async function loadArticles(retryCount = 0) {
  error.value = ''
  if (retryCount === 0) syncRouteQuery()
  const params = new URLSearchParams({
    q: feedState.query,
    channel: feedState.channel,
    host: feedState.host,
    sort: feedState.sort,
    onlyAttachments: String(feedState.onlyAttachments),
    onlyEvents: String(feedState.onlyEvents),
    onlyBookmarked: String(feedState.onlyBookmarked),
    page: String(feedState.page),
    size: String(feedState.size),
  })
  const queryKey = params.toString()
  const hasCacheHit = retryCount === 0 && feedState.cachedKey === queryKey && Boolean(feedState.cachedFeed?.items?.length)
  if (hasCacheHit) {
    feed.value = feedState.cachedFeed
    restoreSavedScroll()
  } else {
    loading.value = true
  }
  try {
    const res = await apiRequest(`/api/articles?${queryKey}`)
    feed.value = res
    feedState.cachedKey = queryKey
    feedState.cachedFeed = res
    feedState.page = res.page
    feedState.lastArticleIds = (res.items || []).map((i) => i.id)
    // 重试成功后补拉侧栏数据
    if (retryCount > 0) loadSideData()
  } catch (e) {
    if (retryCount < 4 && (!e.status || e.status >= 500)) {
      error.value = `后端服务正在初始化，正在自动重试 (${retryCount + 1}/4)...`
      setTimeout(() => loadArticles(retryCount + 1), 1500)
      return
    }
    if (!hasCacheHit) {
      error.value = e.message || '加载新闻失败'
    }
  } finally {
    loading.value = false
    if (!hasCacheHit && feedState.restoreScroll) {
      restoreSavedScroll()
    }
  }
}

/** 并行拉取热词/日程亮点与公开采集源状态（失败不阻塞主新闻流）。 */
async function loadSideData() {
  try {
    const [hl, srcs] = await Promise.all([
      apiRequest('/api/articles/highlights'),
      apiRequest('/api/sources/public'),
    ])
    highlights.value = hl
    sources.value = srcs
    feedState.cachedHighlights = hl
    feedState.cachedSources = srcs
  } catch {
    // 侧栏数据失败不影响主列表展示
  }
}

// 即时搜索联想、本地历史与全局快捷键
const HISTORY_KEY = 'cqupulse_search_history'
const searchHistory = ref(loadSearchHistory())
const searchInputRef = ref(null)
const showHistory = ref(false)
const liveSuggest = ref({ terms: [], articles: [] })
let suggestTimer = null

function openPalette() {
  window.dispatchEvent(new CustomEvent('cqupulse:open-palette'))
}

async function fetchLiveSuggest(q) {
  const clean = (q || '').trim()
  if (!clean) {
    liveSuggest.value = { terms: [], articles: [] }
    return
  }
  try {
    const params = new URLSearchParams({ q: clean, limit: '5' })
    liveSuggest.value = await apiRequest(`/api/articles/suggest?${params.toString()}`)
  } catch {
    liveSuggest.value = { terms: [], articles: [] }
  }
}

// 输入防抖，减少高频敲击触发的联想请求
watch(() => feedState.query, (val) => {
  clearTimeout(suggestTimer)
  if (!showHistory.value) return
  suggestTimer = setTimeout(() => fetchLiveSuggest(val), 180)
})

function loadSearchHistory() {
  try {
    const arr = JSON.parse(localStorage.getItem(HISTORY_KEY) || '[]')
    return Array.isArray(arr) ? arr.slice(0, 6) : []
  } catch {
    return []
  }
}

function recordSearchHistory(term) {
  const clean = (term || '').trim()
  if (clean.length < 2) return
  const next = [clean, ...searchHistory.value.filter((x) => x !== clean)].slice(0, 6)
  searchHistory.value = next
  localStorage.setItem(HISTORY_KEY, JSON.stringify(next))
}

function clearSearchHistory() {
  searchHistory.value = []
  localStorage.removeItem(HISTORY_KEY)
}

/** 首页快捷键：非输入态按 / 聚焦检索框，Esc 关闭联想浮层。 */
function onGlobalKeydown(ev) {
  const tag = ev.target?.tagName
  const typing = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT'
  if (!typing && ev.key === '/' && !ev.ctrlKey && !ev.metaKey) {
    ev.preventDefault()
    searchInputRef.value?.focus()
    showHistory.value = true
  } else if (ev.key === 'Escape') {
    showHistory.value = false
  }
}

// 筛选提交、分页切换与收藏交互

function applyFilter() {
  showHistory.value = false
  recordSearchHistory(feedState.query)
  feedState.page = 1
  feedState.scrollY = 0
  feedState.restoreScroll = false
  loadArticles()
}

function pickChannel(ch) {
  feedState.channel = ch
  applyFilter()
}

function pickHotTerm(term) {
  feedState.query = term
  applyFilter()
}

function changePage(next) {
  if (next < 1 || next > feed.value.totalPages) return
  feedState.page = next
  feedState.scrollY = 0
  feedState.restoreScroll = false
  loadArticles()
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

function changeSize(nextSize) {
  setPageSize(nextSize)
  loadArticles()
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

const homeToast = ref('')
let homeToastTimer = null

function notifyHome(msg) {
  homeToast.value = msg
  clearTimeout(homeToastTimer)
  homeToastTimer = setTimeout(() => { homeToast.value = '' }, 2200)
}

/** 切换单篇文章收藏（阻止冒泡以免误触发卡片跳转；“仅收藏”模式下取消时自动刷新列表）。 */
async function toggleBookmark(item, ev) {
  if (ev) ev.stopPropagation()
  try {
    const res = await apiRequest(`/api/articles/${item.id}/bookmark`, { method: 'POST' })
    item.bookmarked = res.bookmarked
    notifyHome(res.bookmarked
      ? (authState.authenticated ? '已同步收藏至个人云端空间' : '已加入收藏（登录个人空间可跨设备同步）')
      : '已取消收藏')
    if (feedState.onlyBookmarked && !res.bookmarked) {
      loadArticles()
    }
  } catch {
    // ignore
  }
}

// 格式化与报刊版面切片

function shortDate(dt) {
  return dt ? String(dt).slice(0, 10) : ''
}

function shortSource(host) {
  if (!host) return ''
  if (host === 'www.cqu.edu.cn') return '重大官网'
  if (host === 'news.cqu.edu.cn') return '重大新闻网'
  if (host === 'lib.cqu.edu.cn') return '重大图书馆'
  return host.replace('.cqu.edu.cn', '')
}

const leadItem = computed(() => feed.value.items[0] || null)
const restItems = computed(() => feed.value.items.slice(1))

// 报刊分栏切片：总数 >= 4 时切出 2 篇左栏副头条与最多 4 篇中栏要闻，第 8 篇起落入底部通栏续闻，
// 配合模板 is-cols-1/2/4 保证不同分页档位下续闻网格末行无空洞
const edSubItems = computed(() => (feed.value.items.length >= 4 ? feed.value.items.slice(1, 3) : []))
const edWireItems = computed(() => (feed.value.items.length >= 4 ? feed.value.items.slice(3, 7) : feed.value.items.slice(1)))
const edMoreItems = computed(() => (feed.value.items.length > 7 ? feed.value.items.slice(7) : []))

// 支持原生 View Transitions 时关闭 Vue 降级 <Transition>，避免双重动画叠加
const supportsViewTransition = typeof document !== 'undefined' && typeof document.startViewTransition === 'function'
const activeSourcesCount = computed(() => sources.value.filter((s) => s.enabled && !s.complianceDemo).length)

const editionDate = computed(() => {
  const now = new Date()
  const weekdays = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六']
  return `${now.getFullYear()}年${now.getMonth() + 1}月${now.getDate()}日 · ${weekdays[now.getDay()]}`
})

const activeFilterChips = computed(() => {
  const list = []
  if (feedState.query.trim()) list.push({ key: 'query', label: `关键词：${feedState.query.trim()}` })
  if (feedState.channel !== '全部') list.push({ key: 'channel', label: `频道：${feedState.channel}` })
  if (feedState.host !== 'ALL') list.push({ key: 'host', label: `来源：${shortSource(feedState.host)}` })
  if (feedState.sort !== 'latest') {
    const s = sortOptions.find((x) => x.value === feedState.sort)
    list.push({ key: 'sort', label: `排序：${s ? s.label : feedState.sort}` })
  }
  if (feedState.onlyEvents) list.push({ key: 'onlyEvents', label: '仅日程/讲座' })
  if (feedState.onlyAttachments) list.push({ key: 'onlyAttachments', label: '仅含附件' })
  if (feedState.onlyBookmarked) list.push({ key: 'onlyBookmarked', label: '仅我的收藏' })
  return list
})

function dismissFilter(key) {
  if (key === 'query') feedState.query = ''
  else if (key === 'channel') feedState.channel = '全部'
  else if (key === 'host') feedState.host = 'ALL'
  else if (key === 'sort') feedState.sort = 'latest'
  else if (key === 'onlyEvents') feedState.onlyEvents = false
  else if (key === 'onlyAttachments') feedState.onlyAttachments = false
  else if (key === 'onlyBookmarked') feedState.onlyBookmarked = false
  applyFilter()
}

const currentExportUrl = computed(() => {
  const params = new URLSearchParams({
    format: 'csv',
    q: feedState.query,
    channel: feedState.channel,
    host: feedState.host,
    sort: feedState.sort,
    onlyAttachments: String(feedState.onlyAttachments),
    onlyEvents: String(feedState.onlyEvents),
  })
  return `/api/articles/export?${params.toString()}`
})

// 点击检索框外部区域收起联想与历史浮层
function onDocClick(ev) {
  if (showHistory.value && !ev.target?.closest?.('.search-wrap')) {
    showHistory.value = false
  }
}

onMounted(() => {
  hydrateFromRoute()
  loadArticles()
  loadSideData()
  window.addEventListener('keydown', onGlobalKeydown)
  document.addEventListener('click', onDocClick)
})

onUnmounted(() => {
  window.removeEventListener('keydown', onGlobalKeydown)
  document.removeEventListener('click', onDocClick)
})
</script>

<template>
  <div class="home-shell">
    <!-- 皮肤视图切换容器：支持原生 View Transitions 时关闭 Vue 降级过渡，避免动效重叠 -->
    <Transition :name="supportsViewTransition ? '' : 'skin-fallback'" mode="out-in">
    <!-- 视图 1：报刊头版风（Editorial Gazette · 6 区块宽版报刊网格） -->
    <div v-if="uiPrefs.skin === 'editorial'" key="editorial" class="editorial-page">
      <!-- 顶部报眉信息条：当日刊期、累计聚合统计与全局操作入口 -->
      <div class="ed-top-strip">
        <div class="mono ed-meta-left">
          <span>{{ editionDate }}</span>
          <span>重庆大学校内资讯聚合 · 累计 {{ highlights.totalArticles }} 篇 · 多源归并 {{ highlights.totalMergedAliases }} 篇</span>
        </div>
        <div class="ed-meta-right">
          <button class="btn mono" @click="openPalette" title="打开全局命令与快搜面板 (Ctrl+K)">⌕ ⌘K</button>
          <button class="btn" @click="router.push('/insights')">📊 校园洞察</button>
          <StyleSwitcher />
          <UserMenu />
        </div>
      </div>

      <!-- 报刊居中主报头（Masthead） -->
      <header class="ed-masthead">
        <div class="ed-masthead-kicker">
          <BrandMark :size="22" />
          <span class="mono ed-kicker">CHONGQING UNIVERSITY CAMPUS CHRONICLE · CQU PULSE</span>
        </div>
        <h1 class="title-font ed-brand">重 大 脉 动</h1>
        <p class="ed-subtitle">把分散在校园各处的消息，带到同一张版面上 · 重庆大学多源资讯聚合</p>
      </header>

      <!-- 频道导航、多维过滤与即时联想检索栏 -->
      <div class="ed-nav-bar">
        <div class="ed-channels">
          <button
            v-for="ch in channels"
            :key="ch"
            :class="{ active: feedState.channel === ch }"
            @click="pickChannel(ch)"
          >
            {{ ch }}<sup v-if="chCount(ch)" class="ch-cnt mono">{{ chCount(ch) }}</sup>
          </button>
        </div>
        <div class="ed-tools">
          <select v-model="feedState.host" @change="applyFilter" class="mini-select" aria-label="来源筛选">
            <option v-for="h in hostOptions" :key="h.value" :value="h.value">{{ h.label }}</option>
          </select>
          <select v-model="feedState.sort" @change="applyFilter" class="mini-select" aria-label="排序方式">
            <option v-for="s in sortOptions" :key="s.value" :value="s.value">{{ s.label }}</option>
          </select>
          <label class="toggle-chip">
            <input type="checkbox" v-model="feedState.onlyEvents" @change="applyFilter" /> 日程/讲座
          </label>
          <label class="toggle-chip">
            <input type="checkbox" v-model="feedState.onlyAttachments" @change="applyFilter" /> 含附件
          </label>
          <label class="toggle-chip">
            <input type="checkbox" v-model="feedState.onlyBookmarked" @change="applyFilter" /> 收藏
          </label>
          <form class="ed-search search-wrap" @submit.prevent="applyFilter">
            <input
              ref="searchInputRef"
              v-model="feedState.query"
              placeholder="检索新闻 / 讲座 (快捷键 /)"
              @focus="showHistory = true"
            />
            <button type="submit">检索</button>
            <div v-if="showHistory && (liveSuggest.articles.length || searchHistory.length)" class="hist-pop">
              <template v-if="feedState.query.trim() && liveSuggest.articles.length">
                <div class="hist-hd"><span>即时文章联想</span><span class="mono">{{ liveSuggest.articles.length }} 篇</span></div>
                <div class="sug-list">
                  <button type="button" v-for="sa in liveSuggest.articles" :key="sa.id" class="sug-row" @click="openArticle(sa.id)">
                    <span class="pill">{{ sa.channel }}</span>
                    <span class="sug-title" v-html="sa.highlightedTitle"></span>
                  </button>
                </div>
              </template>
              <template v-if="searchHistory.length">
                <div class="hist-hd" style="margin-top:6px"><span>最近搜索</span><button type="button" @click="clearSearchHistory">清空</button></div>
                <div class="hist-tags">
                  <button type="button" v-for="t in searchHistory" :key="t" @click="pickHotTerm(t)">{{ t }}</button>
                </div>
              </template>
            </div>
          </form>
          <button v-if="hasActiveFilters" class="clear-link" @click="clearAllFilters">清空筛选</button>
        </div>
      </div>

      <!-- 已激活筛选条件芯片条与 CSV 导出入口 -->
      <div v-if="activeFilterChips.length" class="active-filter-bar">
        <span class="muted-xs">当前筛选（命中 <strong class="mono">{{ feed.total }}</strong> 篇）：</span>
        <button v-for="c in activeFilterChips" :key="c.key" class="filter-chip" @click="dismissFilter(c.key)">
          {{ c.label }} <span>×</span>
        </button>
        <a :href="currentExportUrl" class="chip-export mono">⬇ 导出筛选 CSV</a>
      </div>

      <!-- 加载骨架屏 / 异常态 / 空态（RBAC：仅管理员展示前往爬虫控制台按钮） -->
      <div v-if="loading" class="skel-editorial">
        <div class="skel-block" style="height:360px"></div>
        <div class="skel-col"><div class="skel-block" v-for="i in 4" :key="i" style="height:82px"></div></div>
        <div class="skel-block" style="height:320px"></div>
      </div>
      <div v-else-if="error" class="empty-state status-err">{{ error }}</div>
      <div v-else-if="!feed.items.length" class="empty-state">
        <svg class="empty-svg" viewBox="0 0 64 64" fill="none" aria-hidden="true">
          <rect x="10" y="12" width="44" height="40" rx="6" stroke="currentColor" stroke-width="2.2" opacity="0.45" />
          <path d="M18 24H46M18 32H36M18 40H30" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" opacity="0.55" />
          <circle cx="44" cy="40" r="7" stroke="var(--accent)" stroke-width="2.4" />
          <path d="M49 45L54 50" stroke="var(--accent)" stroke-width="2.4" stroke-linecap="round" />
        </svg>
        <div>暂无匹配的新闻条目。</div>
        <div class="empty-actions">
          <button v-if="hasActiveFilters" class="btn" @click="clearAllFilters">重置全部筛选</button>
          <button v-if="authState.authenticated && authState.role === 'ADMIN'" class="btn btn-primary" @click="router.push('/admin')">前往爬虫控制台</button>
        </div>
      </div>

      <!-- 报刊头版主体：5fr / 4fr / 3fr 三栏主版面 + 通栏续闻带 -->
      <template v-else>
        <div class="ed-grid">
        <!-- 左栏（5fr）：01 头版头条（带共享过渡封面 .vt-hero-cover）+ 02 头版关注双列副头条 -->
        <section class="ed-col-lead" v-if="leadItem">
          <div class="ed-sec-head">
            <span class="ed-sec-title"><span class="ed-num mono">01</span>头版头条</span>
            <span class="ed-sec-sub mono">{{ leadItem.channel }} · {{ shortDate(leadItem.publishedAt) }}</span>
          </div>
          <article class="ed-lead-story" @click="openArticle(leadItem.id)">
            <div class="ed-plate vt-hero-cover" :style="hasUsableCover(leadItem) ? {} : { background: cardGradient(0) }">
              <img v-if="hasUsableCover(leadItem)" :src="leadItem.coverImageUrl" :alt="leadItem.title" @error="markBrokenCover(leadItem.id)" />
              <div v-else class="ed-plate-fallback">
                <span class="mono">{{ shortSource(leadItem.host) }}</span>
                <strong class="title-font">{{ leadItem.channel }}</strong>
              </div>
            </div>
            <h2 class="title-font ed-lead-title" v-html="leadItem.highlightedTitle"></h2>
            <p class="ed-lead-excerpt" v-html="leadItem.highlightedSummary"></p>
            <div class="ed-lead-foot">
              <span class="mono">{{ leadItem.sourceName }} · 约 {{ leadItem.readMinutes }} 分钟</span>
              <div class="ed-badges">
                <span v-if="leadItem.relevanceScore" class="pill pill-bm25 mono">相关度 {{ leadItem.relevanceScore }}</span>
                <span v-if="isArticleRead(leadItem.id)" class="read-badge">已读</span>
                <span v-if="leadItem.aliasCount > 0" class="pill">多源报道</span>
                <span v-if="leadItem.attachmentCount > 0" class="pill pill-secondary">📎 附件×{{ leadItem.attachmentCount }}</span>
              </div>
            </div>
          </article>

          <div v-if="edSubItems.length" class="ed-sub-stories">
            <div class="ed-sec-head">
              <span class="ed-sec-title"><span class="ed-num mono">02</span>头版关注</span>
              <span class="ed-sec-sub mono">FOCUS</span>
            </div>
            <div class="ed-sub-grid">
              <article
                v-for="sub in edSubItems"
                :key="sub.id"
                class="ed-sub-card"
                :class="{ 'is-read': isArticleRead(sub.id) }"
                @click="openArticle(sub.id)"
              >
                <div class="ed-wire-meta">
                  <span class="ed-wire-ch">{{ sub.channel }}</span>
                  <span class="mono">{{ shortDate(sub.publishedAt) }}</span>
                </div>
                <h3 class="title-font ed-sub-title" v-html="sub.highlightedTitle"></h3>
                <p class="ed-wire-sum" v-html="sub.highlightedSummary"></p>
                <div class="ed-wire-tags">
                  <span v-if="sub.relevanceScore" class="pill pill-bm25 mono">相关度 {{ sub.relevanceScore }}</span>
                  <span v-if="isArticleRead(sub.id)" class="read-badge">已读</span>
                  <span v-if="sub.eventTimeText" class="pill pill-secondary">⏱ {{ sub.eventTimeText }}</span>
                  <span v-if="sub.aliasCount > 0" class="pill">多源报道</span>
                  <button class="mini-star" @click="toggleBookmark(sub, $event)">{{ sub.bookmarked ? '★' : '☆' }}</button>
                </div>
              </article>
            </div>
          </div>
        </section>

        <!-- 中栏（4fr）：03 校内要闻（最多展示 4 条以平衡三栏高度，溢出条目自动流入底部 06 本版续闻） -->
        <section class="ed-col-wire">
          <div class="ed-sec-head">
            <span class="ed-sec-title"><span class="ed-num mono">03</span>校内要闻</span>
            <span class="ed-sec-sub mono">WIRE</span>
          </div>
          <div v-if="!edWireItems.length" class="muted-sm" style="padding:18px 0">
            当前筛选共命中 1 篇头条，点击左栏即可阅读全文，或
            <button class="clear-link" @click="clearAllFilters">清空筛选查看全部</button>。
          </div>
          <div v-else class="ed-wire-list">
            <article
              v-for="item in edWireItems"
              :key="item.id"
              class="ed-wire-item"
              :class="{ 'is-read': isArticleRead(item.id) }"
              @click="openArticle(item.id)"
            >
              <div class="ed-wire-meta">
                <span class="ed-wire-ch">{{ item.channel }} · {{ shortSource(item.host) }}</span>
                <span class="mono">{{ shortDate(item.publishedAt) }}</span>
              </div>
              <h3 class="title-font ed-wire-title" v-html="item.highlightedTitle"></h3>
              <p class="ed-wire-sum" v-html="item.highlightedSummary"></p>
              <div class="ed-wire-tags">
                <span v-if="item.relevanceScore" class="pill pill-bm25 mono">相关度 {{ item.relevanceScore }}</span>
                <span v-if="isArticleRead(item.id)" class="read-badge">已读</span>
                <span v-if="item.eventTimeText" class="pill pill-secondary">⏱ {{ item.eventTimeText }}</span>
                <span v-if="item.aliasCount > 0" class="pill">多源报道</span>
                <span v-if="item.attachmentCount > 0" class="pill pill-muted">📎 {{ item.attachmentCount }} 附件</span>
                <button class="mini-star" @click="toggleBookmark(item, $event)">{{ item.bookmarked ? '★' : '☆' }}</button>
              </div>
            </article>
          </div>
        </section>

        <!-- 右栏（3fr）：04 学术预告与日程年鉴 + 05 近期校园热词云 -->
        <aside class="ed-col-almanac">
          <div class="ed-almanac-box">
            <div class="ed-almanac-head">
              <span class="ed-sec-title"><span class="ed-num mono">04</span>学术预告与日程</span>
              <span class="mono ed-cat">.ICS</span>
            </div>
            <div v-if="!highlights.upcomingEvents.length" class="muted-sm">采集学术预告后自动生成日程栏</div>
            <div v-else class="ed-event-list">
              <div
                v-for="ev in highlights.upcomingEvents.slice(0, 6)"
                :key="ev.id"
                class="ed-event-row"
                @click="openArticle(ev.id)"
              >
                <div class="mono ed-event-time">{{ ev.eventTimeText || shortDate(ev.publishedAt) }}</div>
                <div class="title-font ed-event-title">{{ ev.title }}</div>
                <div v-if="ev.eventLocation" class="ed-event-loc">📍 {{ ev.eventLocation }}</div>
              </div>
            </div>
          </div>

          <div class="ed-terms-box">
            <div class="ed-sec-head">
              <span class="ed-sec-title"><span class="ed-num mono">05</span>近期校园热词</span>
              <span class="ed-sec-sub mono">TRENDING</span>
            </div>
            <div class="ed-term-links">
              <button v-for="ht in highlights.hotTerms" :key="ht.term" @click="pickHotTerm(ht.term)">
                #{{ ht.term }}<span>({{ ht.count }})</span>
              </button>
            </div>
          </div>
        </aside>
        </div>

        <!-- 06 本版续闻通栏网格：按剩余条数自适应 1/2/3/4 列，避免末行空洞 -->
        <section v-if="edMoreItems.length" class="ed-more-band">
          <div class="ed-more-head">
            <span class="ed-sec-title"><span class="ed-num mono">06</span>本版续闻</span>
            <span class="mono muted-xs">
              MORE STORIES · 第 {{ (feedState.page - 1) * feed.size + 8 }}–{{ (feedState.page - 1) * feed.size + feed.items.length }} 条
            </span>
          </div>
          <div
            class="ed-more-grid"
            :class="{
              'is-cols-1': edMoreItems.length === 1,
              'is-cols-2': edMoreItems.length === 2,
              'is-cols-4': edMoreItems.length === 8,
            }"
          >
            <article
              v-for="item in edMoreItems"
              :key="item.id"
              class="ed-more-item"
              :class="{ 'is-read': isArticleRead(item.id) }"
              @click="openArticle(item.id)"
            >
              <div class="ed-wire-meta">
                <span class="ed-wire-ch">{{ item.channel }} · {{ shortSource(item.host) }}</span>
                <span class="mono">{{ shortDate(item.publishedAt) }}</span>
              </div>
              <h3 class="title-font ed-more-title" v-html="item.highlightedTitle"></h3>
              <p class="ed-wire-sum" v-html="item.highlightedSummary"></p>
              <div class="ed-wire-tags">
                <span v-if="item.relevanceScore" class="pill pill-bm25 mono">相关度 {{ item.relevanceScore }}</span>
                <span v-if="isArticleRead(item.id)" class="read-badge">已读</span>
                <span v-if="item.eventTimeText" class="pill pill-secondary">⏱ {{ item.eventTimeText }}</span>
                <span v-if="item.aliasCount > 0" class="pill">多源报道</span>
                <span v-if="item.attachmentCount > 0" class="pill pill-muted">📎 {{ item.attachmentCount }} 附件</span>
                <button class="mini-star" @click="toggleBookmark(item, $event)">{{ item.bookmarked ? '★' : '☆' }}</button>
              </div>
            </article>
          </div>
        </section>
      </template>
    </div>

    <!-- 视图 2：现代视觉卡片流（Modern Visual Magazine） -->
    <div v-else-if="uiPrefs.skin === 'modern'" key="modern" class="modern-page">
      <!-- 吸顶导航顶栏：品牌徽标、胶囊联想搜索框与全局操作组 -->
      <header class="mod-topbar">
        <div class="mod-brand" @click="pickChannel('全部')">
          <BrandMark :size="36" />
          <div>
            <strong>CQU Pulse</strong>
            <div class="muted-xs">重大校园视觉资讯流</div>
          </div>
        </div>

        <form class="mod-search search-wrap" @submit.prevent="applyFilter">
          <input
            ref="searchInputRef"
            v-model="feedState.query"
            placeholder="搜索校内新闻、学术讲座、通知公告... (Ctrl+K)"
            @focus="showHistory = true"
          />
          <button type="submit">搜索</button>
          <div v-if="showHistory && (liveSuggest.articles.length || searchHistory.length)" class="hist-pop">
            <template v-if="feedState.query.trim() && liveSuggest.articles.length">
              <div class="hist-hd"><span>即时文章联想</span><span class="mono">{{ liveSuggest.articles.length }} 篇</span></div>
              <div class="sug-list">
                <button type="button" v-for="sa in liveSuggest.articles" :key="sa.id" class="sug-row" @click="openArticle(sa.id)">
                  <span class="pill">{{ sa.channel }}</span>
                  <span class="sug-title" v-html="sa.highlightedTitle"></span>
                </button>
              </div>
            </template>
            <template v-if="searchHistory.length">
              <div class="hist-hd" style="margin-top:6px"><span>最近搜索</span><button type="button" @click="clearSearchHistory">清空</button></div>
              <div class="hist-tags">
                <button type="button" v-for="t in searchHistory" :key="t" @click="pickHotTerm(t)">{{ t }}</button>
              </div>
            </template>
          </div>
        </form>

        <div class="mod-actions">
          <button class="btn mono" @click="openPalette" title="打开全局命令与快搜面板 (Ctrl+K)">⌕ ⌘K</button>
          <button class="btn" @click="router.push('/insights')">📊 洞察</button>
          <StyleSwitcher />
          <UserMenu />
        </div>
      </header>

      <!-- 现代卡片流主内容区 -->
      <div class="mod-container">
        <!-- 频道胶囊与筛选控件条 -->
        <div class="mod-filter-bar">
          <div class="mod-pills">
            <button
              v-for="ch in channels"
              :key="ch"
              :class="{ active: feedState.channel === ch }"
              @click="pickChannel(ch)"
            >
              {{ ch }}<span v-if="chCount(ch)" class="mod-pill-cnt mono">{{ chCount(ch) }}</span>
            </button>
          </div>
          <div class="mod-toggles">
            <select v-model="feedState.host" @change="applyFilter" class="mini-select" aria-label="来源筛选">
              <option v-for="h in hostOptions" :key="h.value" :value="h.value">{{ h.label }}</option>
            </select>
            <select v-model="feedState.sort" @change="applyFilter" class="mini-select" aria-label="排序方式">
              <option v-for="s in sortOptions" :key="s.value" :value="s.value">{{ s.label }}</option>
            </select>
            <label class="toggle-chip"><input type="checkbox" v-model="feedState.onlyEvents" @change="applyFilter" /> 日程/讲座</label>
            <label class="toggle-chip"><input type="checkbox" v-model="feedState.onlyAttachments" @change="applyFilter" /> 含附件</label>
            <label class="toggle-chip"><input type="checkbox" v-model="feedState.onlyBookmarked" @change="applyFilter" /> 已收藏</label>
            <button v-if="hasActiveFilters" class="clear-link" @click="clearAllFilters">清空</button>
          </div>
        </div>

        <!-- 已激活筛选条件芯片与 CSV 导出 -->
        <div v-if="activeFilterChips.length" class="active-filter-bar" style="margin-bottom:14px">
          <span class="muted-xs">当前筛选（命中 <strong class="mono">{{ feed.total }}</strong> 篇）：</span>
          <button v-for="c in activeFilterChips" :key="c.key" class="filter-chip" @click="dismissFilter(c.key)">
            {{ c.label }} <span>×</span>
          </button>
          <a :href="currentExportUrl" class="chip-export mono">⬇ 导出筛选 CSV</a>
        </div>

        <!-- 骨架屏 / 异常态 / 空态 -->
        <div v-if="loading" class="skel-modern">
          <div class="skel-block" style="height:220px;border-radius:18px"></div>
          <div class="mod-grid">
            <div class="skel-block" v-for="i in 6" :key="i" style="height:240px;border-radius:16px"></div>
          </div>
        </div>
        <div v-else-if="error" class="empty-state status-err">{{ error }}</div>
        <div v-else-if="!feed.items.length" class="empty-state">
          暂无匹配新闻。
          <button v-if="hasActiveFilters" class="btn" style="margin-left:8px" @click="clearAllFilters">重置筛选</button>
        </div>

        <template v-else>
          <!-- 大图头条横幅（Hero Banner，带 .vt-hero-cover 与日程直导按钮） -->
          <article v-if="leadItem" class="mod-hero" :class="{ 'is-read': isArticleRead(leadItem.id) }" @click="openArticle(leadItem.id)">
            <div class="mod-hero-media vt-hero-cover" :style="hasUsableCover(leadItem) ? {} : { background: cardGradient(0) }">
              <img v-if="hasUsableCover(leadItem)" :src="leadItem.coverImageUrl" :alt="leadItem.title" @error="markBrokenCover(leadItem.id)" />
              <div v-else class="mod-hero-overlay">
                <span class="mono">{{ shortSource(leadItem.host) }}</span>
                <strong>{{ leadItem.channel }}</strong>
              </div>
            </div>
            <div class="mod-hero-content">
              <div class="mod-card-meta">
                <div style="display:flex;align-items:center;gap:6px;flex-wrap:wrap">
                  <span class="pill">头条推荐 · {{ leadItem.channel }}</span>
                  <span v-if="leadItem.relevanceScore" class="pill pill-bm25 mono">相关度 {{ leadItem.relevanceScore }}</span>
                  <span v-if="isArticleRead(leadItem.id)" class="read-badge">已读</span>
                  <span v-if="leadItem.aliasCount > 0" class="pill pill-secondary">多源报道×{{ leadItem.aliasCount + 1 }}</span>
                </div>
                <span class="mono muted-xs">{{ shortDate(leadItem.publishedAt) }}</span>
              </div>
              <h2 class="mod-hero-title" v-html="leadItem.highlightedTitle"></h2>
              <p class="mod-hero-desc" v-html="leadItem.highlightedSummary"></p>
              <div class="mod-hero-foot">
                <span class="muted-xs">{{ leadItem.sourceName }} · 约 {{ leadItem.readMinutes }} 分钟</span>
                <div class="mod-foot-right">
                  <a v-if="leadItem.eventTimeText || leadItem.channel === '学术预告'" class="btn btn-secondary" :href="`/api/articles/${leadItem.id}/ics`" @click.stop>📅 导出日历</a>
                  <button class="btn" @click="toggleBookmark(leadItem, $event)">{{ leadItem.bookmarked ? '★ 已收藏' : '☆ 收藏' }}</button>
                </div>
              </div>
            </div>
          </article>

          <!-- 本周高频校园热词丝带 -->
          <div class="mod-ribbon" v-if="highlights.hotTerms.length">
            <span class="muted-xs">本周热词：</span>
            <button v-for="ht in highlights.hotTerms.slice(0, 8)" :key="ht.term" class="pill pill-muted" @click="pickHotTerm(ht.term)">
              {{ ht.term }} ({{ ht.count }})
            </button>
          </div>

          <!-- 三列响应式视觉图文卡片流 -->
          <div class="mod-grid">
            <article
              v-for="(item, idx) in restItems"
              :key="item.id"
              class="mod-card"
              :class="{ 'is-read': isArticleRead(item.id) }"
              @click="openArticle(item.id)"
            >
              <div class="mod-card-cover" :style="hasUsableCover(item) ? {} : { background: cardGradient(idx + 1) }">
                <img v-if="hasUsableCover(item)" :src="item.coverImageUrl" :alt="item.title" @error="markBrokenCover(item.id)" />
                <div v-else class="mod-cover-text">
                  <span>{{ item.channel }}</span>
                  <span class="mono">{{ shortDate(item.publishedAt).slice(5) }}</span>
                </div>
              </div>
              <div class="mod-card-body">
                <div class="mod-card-meta">
                  <div style="display:flex;align-items:center;gap:6px;flex-wrap:wrap">
                    <span class="pill">{{ item.channel }}</span>
                    <span v-if="item.relevanceScore" class="pill pill-bm25 mono">相关度 {{ item.relevanceScore }}</span>
                    <span v-if="isArticleRead(item.id)" class="read-badge">已读</span>
                  </div>
                  <span class="mono muted-xs">{{ shortDate(item.publishedAt) }}</span>
                </div>
                <h3 class="mod-card-title" v-html="item.highlightedTitle"></h3>
                <p class="mod-card-sum" v-html="item.highlightedSummary"></p>
                <div class="mod-card-foot">
                  <span v-if="item.eventTimeText" class="pill pill-secondary">⏱ {{ item.eventTimeText }}</span>
                  <span v-else class="muted-xs">{{ item.sourceName }}</span>
                  <div class="mod-foot-right">
                    <span v-if="item.attachmentCount > 0" class="muted-xs">📎{{ item.attachmentCount }}</span>
                    <button class="mini-star" @click="toggleBookmark(item, $event)">{{ item.bookmarked ? '★' : '☆' }}</button>
                  </div>
                </div>
              </div>
            </article>
          </div>
        </template>
      </div>
    </div>

    <!-- 视图 3：极简高频情报台（Compact Briefing Workbench） -->
    <div v-else key="compact" class="compact-page">
      <!-- 左侧固定导航轨：快搜入口、频道计数列表、公开采集源健康/Robots 合规状态与紧凑用户菜单 -->
      <aside class="cmp-rail">
        <div class="cmp-rail-top">
          <div class="cmp-brand">
            <BrandMark :size="24" />
            <strong class="mono">CQU.PULSE</strong>
            <span class="pill mono">v1.0</span>
          </div>
          <button class="btn" style="width:100%;margin-bottom:6px" @click="openPalette">⌕ ⌘K 全局快搜</button>
          <button class="btn" style="width:100%;margin-bottom:8px" @click="router.push('/insights')">📊 校园数据洞察</button>

          <div class="cmp-section-label mono">CHANNELS</div>
          <div class="cmp-nav">
            <button
              v-for="ch in channels"
              :key="ch"
              :class="{ active: feedState.channel === ch }"
              @click="pickChannel(ch)"
            >
              <span># {{ ch }}</span>
              <span class="mono">{{ ch === '全部' ? highlights.totalArticles : (highlights.channelCounts[ch] || 0) }}</span>
            </button>
          </div>

          <div class="cmp-section-label mono">SOURCES</div>
          <div class="cmp-sources mono">
            <div v-for="s in sources" :key="s.code" class="cmp-src-row">
              <span class="cmp-src-name" :title="s.siteName + ' · ' + s.name">{{ s.name }}</span>
              <span :class="s.complianceDemo ? 'status-warn' : (s.lastStatus === 'FAILED' ? 'status-err' : 'status-ok')">
                {{ s.complianceDemo ? 'ROBOTS' : s.lastStatus }}
              </span>
            </div>
          </div>
        </div>

        <UserMenu :compact="true" />
      </aside>

      <!-- 右侧情报主区：命令行检索条、等宽统计过滤栏与高密度编号信息流 -->
      <main class="cmp-main">
        <div class="cmp-cmdbar">
          <form class="cmp-search search-wrap" @submit.prevent="applyFilter">
            <span class="mono cmp-slash">/</span>
            <input
              ref="searchInputRef"
              v-model="feedState.query"
              placeholder="按关键词、讲座或通知检索（快捷键 / 或 Ctrl+K）..."
              @focus="showHistory = true"
            />
            <button type="submit" class="btn">检索</button>
            <div v-if="showHistory && (liveSuggest.articles.length || searchHistory.length)" class="hist-pop">
              <template v-if="feedState.query.trim() && liveSuggest.articles.length">
                <div class="hist-hd"><span>即时文章联想</span><span class="mono">{{ liveSuggest.articles.length }} 篇</span></div>
                <div class="sug-list">
                  <button type="button" v-for="sa in liveSuggest.articles" :key="sa.id" class="sug-row" @click="openArticle(sa.id)">
                    <span class="pill">{{ sa.channel }}</span>
                    <span class="sug-title" v-html="sa.highlightedTitle"></span>
                  </button>
                </div>
              </template>
              <template v-if="searchHistory.length">
                <div class="hist-hd" style="margin-top:6px"><span>最近搜索</span><button type="button" @click="clearSearchHistory">清空</button></div>
                <div class="hist-tags">
                  <button type="button" v-for="t in searchHistory" :key="t" @click="pickHotTerm(t)">{{ t }}</button>
                </div>
              </template>
            </div>
          </form>
          <StyleSwitcher />
        </div>

        <div class="cmp-stats mono">
          <span>TOTAL: <strong>{{ feed.total }}</strong></span>
          <span>MERGED: <strong>{{ highlights.totalMergedAliases }}</strong></span>
          <span>ATTACH: <strong>{{ highlights.totalAttachments }}</strong></span>
          <select v-model="feedState.host" @change="applyFilter" class="mini-select" aria-label="来源筛选">
            <option v-for="h in hostOptions" :key="h.value" :value="h.value">{{ h.label }}</option>
          </select>
          <select v-model="feedState.sort" @change="applyFilter" class="mini-select" aria-label="排序方式">
            <option v-for="s in sortOptions" :key="s.value" :value="s.value">{{ s.label }}</option>
          </select>
          <label class="toggle-chip"><input type="checkbox" v-model="feedState.onlyEvents" @change="applyFilter" /> EVENTS</label>
          <label class="toggle-chip"><input type="checkbox" v-model="feedState.onlyAttachments" @change="applyFilter" /> FILES</label>
          <label class="toggle-chip"><input type="checkbox" v-model="feedState.onlyBookmarked" @change="applyFilter" /> SAVED</label>
          <button v-if="hasActiveFilters" class="clear-link" @click="clearAllFilters">RESET</button>
        </div>

        <div v-if="activeFilterChips.length" class="active-filter-bar cmp-filter-bar">
          <span class="muted-xs">当前筛选（命中 <strong class="mono">{{ feed.total }}</strong> 篇）：</span>
          <button v-for="c in activeFilterChips" :key="c.key" class="filter-chip" @click="dismissFilter(c.key)">
            {{ c.label }} <span>×</span>
          </button>
          <a :href="currentExportUrl" class="chip-export mono">⬇ 导出筛选 CSV</a>
        </div>

        <div v-if="loading" class="cmp-skel">
          <div class="skel-block" v-for="i in 8" :key="i" style="height:54px;border-radius:8px"></div>
        </div>
        <div v-else-if="error" class="empty-state status-err">{{ error }}</div>
        <div v-else-if="!feed.items.length" class="empty-state">暂无记录</div>

        <div v-else class="cmp-rows">
          <div
            v-for="(item, idx) in feed.items"
            :key="item.id"
            class="cmp-row"
            :class="{ 'is-read': isArticleRead(item.id) }"
            @click="openArticle(item.id)"
          >
            <span class="mono cmp-idx">{{ String((feedState.page - 1) * feed.size + idx + 1).padStart(2, '0') }}</span>
            <div class="cmp-row-body">
              <div class="cmp-row-top">
                <span class="pill mono">{{ item.channel }}</span>
                <span class="cmp-row-title" v-html="item.highlightedTitle"></span>
                <span v-if="item.relevanceScore" class="pill pill-bm25 mono">相关度 {{ item.relevanceScore }}</span>
                <span v-if="isArticleRead(item.id)" class="read-badge">已读</span>
                <span v-if="item.eventTimeText" class="pill pill-secondary mono">{{ item.eventTimeText }}</span>
                <span v-if="item.attachmentCount > 0" class="mono muted-xs">[📎{{ item.attachmentCount }}]</span>
                <span v-if="item.aliasCount > 0" class="mono cmp-merge">[MERGE×{{ item.aliasCount + 1 }}]</span>
              </div>
              <div class="cmp-row-sub" v-html="item.highlightedSummary"></div>
            </div>
            <div class="cmp-row-right mono">
              <div>{{ shortDate(item.publishedAt) }}</div>
              <div class="muted-xs">{{ shortSource(item.host) }}</div>
            </div>
            <button class="mini-star" @click="toggleBookmark(item, $event)">{{ item.bookmarked ? '★' : '☆' }}</button>
          </div>
        </div>
      </main>
    </div>
    </Transition>

    <!-- 通用分页条 -->
    <PaginationBar
      :page="feedState.page"
      :size="feedState.size"
      :total="feed.total"
      :total-pages="feed.totalPages"
      :options="[10, 15, 25]"
      @update:page="changePage"
      @update:size="changeSize"
    />

    <!-- 全局页脚、回到顶部浮钮与收藏反馈 Toast -->
    <AppFooter />
    <BackToTop />
    <div v-if="homeToast" class="home-toast no-print">{{ homeToast }}</div>
  </div>
</template>

<style scoped>
/* 首页通用壳层、筛选控件与搜索联想浮层 */
.home-shell {
  min-height: 100vh;
}
.muted-sm { font-size: 13px; color: var(--muted); }
.muted-xs { font-size: 12px; color: var(--muted); }
.empty-state {
  padding: 56px 20px;
  text-align: center;
  color: var(--muted);
  font-size: 14px;
}
.toggle-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--muted);
  cursor: pointer;
  white-space: nowrap;
}
.mini-select {
  padding: 4px 8px;
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  border-radius: var(--radius);
  font-size: 12px;
  cursor: pointer;
}
.clear-link {
  border: none;
  background: transparent;
  color: var(--accent);
  font-size: 12px;
  font-weight: 600;
  padding: 2px 4px;
  text-decoration: underline;
}
.ed-masthead-kicker {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
}
.search-wrap {
  position: relative;
}
.hist-pop {
  position: absolute;
  top: calc(100% + 6px);
  right: 0;
  left: auto;
  width: min(380px, 88vw);
  max-width: 92vw;
  overflow: hidden;
  z-index: 35;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 10px 12px;
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.14);
}
.mod-search .hist-pop,
.cmp-search .hist-pop {
  left: 0;
  right: 0;
  width: 100%;
}
.hist-hd {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 11.5px;
  color: var(--muted);
  margin-bottom: 8px;
}
.sug-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-bottom: 8px;
  min-width: 0;
  max-width: 100%;
}
.sug-row {
  border: none;
  background: transparent;
  width: 100%;
  max-width: 100%;
  min-width: 0;
  overflow: hidden;
  text-align: left;
  padding: 6px 6px;
  border-radius: 6px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  box-sizing: border-box;
}
.sug-row .pill {
  flex-shrink: 0;
}
.sug-row:hover {
  background: var(--surface-alt);
}
.sug-title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cmp-filter-bar {
  margin: 10px 20px 4px;
}
.home-toast {
  position: fixed;
  left: 50%;
  bottom: 28px;
  transform: translateX(-50%);
  z-index: 90;
  background: #111827;
  color: #fff;
  padding: 8px 18px;
  border-radius: 999px;
  font-size: 13px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.24);
}

/* 频道角标、BM25 徽标、已读弱化与级联入场动效 */
.ch-cnt {
  font-size: 10px;
  margin-left: 2px;
  opacity: 0.72;
}
.pill-bm25 {
  background: var(--secondary-bg);
  color: var(--secondary);
  font-weight: 700;
}
.read-badge {
  font-size: 10.5px;
  padding: 1px 6px;
  border-radius: 999px;
  border: 1px solid var(--border);
  color: var(--muted);
  background: var(--surface-alt);
}
/* 已读条目标题轻微降权，辅助读者快速辨识未读增量资讯 */
.is-read .ed-wire-title,
.is-read .ed-sub-title,
.is-read .ed-more-title,
.is-read .mod-card-title,
.is-read .cmp-row-title {
  opacity: 0.72;
}
/* 不支持 View Transitions API 时的 Vue 降级切换动效 */
.skin-fallback-enter-active,
.skin-fallback-leave-active {
  transition: opacity 0.18s cubic-bezier(0.22, 1, 0.36, 1), transform 0.18s cubic-bezier(0.22, 1, 0.36, 1);
}
.skin-fallback-enter-from { opacity: 0; transform: translateY(4px); }
.skin-fallback-leave-to { opacity: 0; transform: translateY(-2px); }

/* 前 6 条列表项按 20ms 步进级联入场，兼顾节奏感与响应速度 */
.ed-wire-item,
.ed-more-item,
.mod-card,
.cmp-row {
  animation: cqu-settle 200ms cubic-bezier(0.22, 1, 0.36, 1) backwards;
}
.ed-wire-item:nth-child(2), .ed-more-item:nth-child(2), .mod-card:nth-child(2), .cmp-row:nth-child(2) { animation-delay: 20ms; }
.ed-wire-item:nth-child(3), .ed-more-item:nth-child(3), .mod-card:nth-child(3), .cmp-row:nth-child(3) { animation-delay: 40ms; }
.ed-wire-item:nth-child(4), .ed-more-item:nth-child(4), .mod-card:nth-child(4), .cmp-row:nth-child(4) { animation-delay: 60ms; }
.ed-more-item:nth-child(5), .mod-card:nth-child(5), .cmp-row:nth-child(5) { animation-delay: 80ms; }
.ed-more-item:nth-child(6), .mod-card:nth-child(6), .cmp-row:nth-child(6) { animation-delay: 100ms; }

@media (prefers-reduced-motion: reduce) {
  .ed-wire-item, .ed-more-item, .mod-card, .cmp-row { animation: none; }
  .skin-fallback-enter-active, .skin-fallback-leave-active { transition: none; }
}
.hist-hd button {
  border: none;
  background: transparent;
  color: var(--accent);
  font-size: 11.5px;
  padding: 0;
}
.hist-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.hist-tags button {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  color: var(--text);
  padding: 3px 9px;
  border-radius: 999px;
  font-size: 12px;
}
.hist-tags button:hover {
  border-color: var(--accent);
  color: var(--accent);
}

/* 骨架屏闪烁占位（Shimmer）与通用辅助 */
.skel-editorial {
  display: grid;
  grid-template-columns: 5fr 4fr 3fr;
  gap: 24px;
  padding: 10px 0 30px;
}
.skel-col { display: grid; gap: 12px; }
.skel-modern { display: grid; gap: 18px; }
.skel-block {
  border-radius: var(--radius);
  background: linear-gradient(90deg, var(--surface-alt) 25%, var(--border) 50%, var(--surface-alt) 75%);
  background-size: 200% 100%;
  animation: shimmer 1.4s infinite linear;
}
@keyframes shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}
.mini-star {
  border: none;
  background: transparent;
  color: var(--accent);
  font-size: 15px;
  padding: 2px 4px;
}
.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 16px;
  padding: 24px 16px 36px;
}

/* 视图 1 样式：报刊头版风（Editorial Gazette） */
.editorial-page {
  max-width: 1280px;
  margin: 0 auto;
  padding: 18px 24px 10px;
}
.ed-top-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border);
  font-size: 12px;
  color: var(--muted);
}
.ed-meta-left {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
}
.ed-meta-right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.ed-masthead {
  text-align: center;
  padding: 24px 0 20px;
  border-bottom: 3px double var(--rule);
}
.ed-kicker {
  font-size: 11.5px;
  letter-spacing: 0.28em;
  color: var(--accent);
  font-weight: 600;
}
.ed-brand {
  font-size: clamp(36px, 4.2vw, 48px);
  font-weight: 800;
  letter-spacing: 0.2em;
  margin: 8px 0 6px;
  line-height: 1.12;
}
.ed-subtitle {
  margin: 0;
  font-size: 14px;
  color: var(--muted);
}
.ed-nav-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 13px 0;
  margin-bottom: 24px;
  border-bottom: 1px solid var(--border);
}
.ed-channels {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
}
.ed-channels button {
  border: none;
  background: transparent;
  padding: 4px 0;
  font-size: 14px;
  font-weight: 500;
  color: var(--muted);
  border-bottom: 2px solid transparent;
  transition: color 0.16s ease, border-color 0.16s ease;
}
.ed-channels button:hover {
  color: var(--text);
}
.ed-channels button.active {
  color: var(--accent);
  font-weight: 700;
  border-bottom-color: var(--accent);
}
.ed-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
}
.ed-search {
  display: flex;
  align-items: center;
  border-bottom: 1px solid var(--rule);
}
.ed-search input {
  border: none;
  background: transparent;
  padding: 4px 6px;
  font-size: 13px;
  outline: none;
  width: 180px;
}
.ed-search button {
  border: none;
  background: transparent;
  color: var(--accent);
  font-size: 12px;
  font-weight: 600;
  padding: 4px 6px;
}
/* 报刊头版经典 5:4:3 三栏主网格与栏间垂直报线 */
.ed-grid {
  display: grid;
  grid-template-columns: 5fr 4fr 3fr;
  gap: 0;
}
.ed-col-lead {
  padding-right: 26px;
  border-right: 1px solid var(--border);
}
.ed-col-wire {
  padding: 0 26px;
  border-right: 1px solid var(--border);
}
.ed-col-almanac {
  padding-left: 26px;
  display: flex;
  flex-direction: column;
  gap: 22px;
}
.ed-lead-story { cursor: pointer; }
.ed-lead-top {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  margin-bottom: 10px;
}
.ed-cat {
  color: var(--accent);
  font-weight: 700;
}
.ed-plate {
  height: 220px;
  margin-bottom: 14px;
  overflow: hidden;
  border: 1px solid var(--border);
}
.ed-plate img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.ed-plate-fallback {
  height: 100%;
  padding: 18px;
  color: #fff;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  gap: 4px;
}
.ed-plate-fallback strong { font-size: 24px; }
.ed-lead-title {
  font-size: 28px;
  font-weight: 700;
  line-height: 1.32;
  letter-spacing: -0.01em;
  margin: 0 0 11px;
}
.ed-lead-story:hover .ed-lead-title { text-decoration: underline; }
.ed-lead-excerpt {
  font-size: 15px;
  color: var(--muted);
  line-height: 1.75;
  margin: 0 0 15px;
}
.ed-lead-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px dotted var(--border);
  font-size: 12.5px;
  color: var(--muted);
}
.ed-badges { display: flex; flex-wrap: wrap; gap: 6px; }
.ed-sec-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 8px 0 9px;
  margin-bottom: 14px;
  border-top: 2px solid var(--rule);
  border-bottom: 1px solid var(--border);
}
.ed-sec-title {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 14.5px;
  font-weight: 800;
  letter-spacing: 0.05em;
  color: var(--text);
}
.ed-sec-sub {
  font-size: 11.5px;
  color: var(--muted);
  letter-spacing: 0.06em;
  white-space: nowrap;
}
.ed-num {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 1px 6px;
  border-radius: 2px;
  background: var(--accent);
  color: #fff;
  font-size: 11px;
  font-weight: 700;
  line-height: 1.45;
  letter-spacing: 0.04em;
}
.ed-wire-item {
  padding: 15px 0;
  border-bottom: 1px solid var(--border);
  cursor: pointer;
}
.ed-wire-item:first-child { padding-top: 0; }
.ed-wire-item:last-child { border-bottom: none; padding-bottom: 0; }
.ed-wire-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--muted);
  margin-bottom: 5px;
}
.ed-wire-ch { color: var(--secondary); font-weight: 600; }
.ed-wire-title {
  font-size: 17.5px;
  font-weight: 700;
  line-height: 1.42;
  margin: 0 0 7px;
}
.ed-wire-item:hover .ed-wire-title { text-decoration: underline; }
.ed-wire-sum {
  font-size: 13.5px;
  line-height: 1.65;
  color: var(--muted);
  margin: 0 0 9px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.ed-wire-tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
/* 06 本版续闻通栏带：默认 3 列，配合 is-cols-1 / 2 / 4 消除末行孤儿卡片 */
.ed-more-band {
  margin-top: 30px;
  padding-top: 18px;
  border-top: 3px double var(--rule);
}
.ed-more-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 10px;
  margin-bottom: 18px;
  border-bottom: 1px solid var(--border);
}
.ed-more-label {
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 0.1em;
}
.ed-more-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 20px 28px;
}
.ed-more-grid.is-cols-1 { grid-template-columns: minmax(0, 1fr); }
.ed-more-grid.is-cols-2 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.ed-more-grid.is-cols-4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.ed-more-item {
  display: flex;
  flex-direction: column;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border);
  cursor: pointer;
}
.ed-more-title {
  font-size: 16.5px;
  font-weight: 700;
  line-height: 1.44;
  margin: 0 0 7px;
}
.ed-more-item:hover .ed-more-title {
  color: var(--accent);
  text-decoration: underline;
}
.ed-more-item .ed-wire-tags {
  margin-top: auto;
}
.ed-almanac-box {
  background: var(--surface-alt);
  border-top: 2px solid var(--rule);
  padding: 8px 16px 16px;
}
.ed-almanac-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding-bottom: 9px;
  margin-bottom: 12px;
  border-bottom: 1px solid var(--border);
}
.ed-event-list {
  display: grid;
  gap: 12px;
}
.ed-event-row {
  padding-bottom: 10px;
  border-bottom: 1px dotted var(--border);
  cursor: pointer;
}
.ed-event-row:last-child { border-bottom: none; padding-bottom: 0; }
.ed-event-time { font-size: 12px; color: var(--accent); font-weight: 600; }
.ed-event-title { font-size: 14.5px; font-weight: 700; line-height: 1.42; margin-top: 3px; }
.ed-event-loc { font-size: 12.5px; color: var(--muted); margin-top: 3px; }
.ed-term-links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 12px;
}
.ed-term-links button {
  border: none;
  background: transparent;
  padding: 0;
  font-size: 13px;
  color: var(--text);
}
.ed-term-links button span { color: var(--muted); font-size: 12px; margin-left: 2px; }
.ed-term-links button:hover { color: var(--accent); text-decoration: underline; }

/* 视图 2 样式：现代视觉卡片流（Modern Visual Feed） */
.mod-topbar {
  position: sticky;
  top: 0;
  z-index: 20;
  background: var(--surface);
  border-bottom: 1px solid var(--border);
  padding: 12px 24px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
}
.mod-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  cursor: pointer;
}
.mod-logo {
  width: 36px;
  height: 36px;
  border-radius: 12px;
  background: linear-gradient(135deg, #1664C0, #0F766E);
  color: #fff;
  display: grid;
  place-items: center;
  font-weight: 800;
  font-size: 16px;
}
.mod-search {
  flex: 1;
  max-width: 440px;
  min-width: 200px;
  display: flex;
  background: var(--surface-alt);
  border-radius: 999px;
  padding: 4px 6px 4px 16px;
}
.mod-search input {
  border: none;
  background: transparent;
  outline: none;
  font-size: 13px;
  flex: 1;
}
.mod-search > button {
  border: none;
  background: var(--accent);
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  padding: 6px 14px;
  border-radius: 999px;
}
.mod-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}
.mod-container {
  max-width: 1240px;
  margin: 0 auto;
  padding: 20px 24px;
  display: grid;
  gap: 20px;
}
.mod-filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.mod-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.mod-pills button {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--muted);
  padding: 6px 15px;
  border-radius: 999px;
  font-size: 13.5px;
  font-weight: 500;
  transition: background-color 0.16s ease, color 0.16s ease, border-color 0.16s ease;
}
.mod-pill-cnt {
  font-size: 11px;
  opacity: 0.72;
}
.mod-pills button.active {
  background: var(--accent);
  border-color: var(--accent);
  color: #fff;
}
.mod-toggles {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 12px;
}
.mod-hero {
  display: grid;
  grid-template-columns: 5fr 7fr;
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 20px;
  overflow: hidden;
  cursor: pointer;
  box-shadow: 0 6px 24px rgba(15, 29, 46, 0.06);
}
.mod-hero-media {
  min-height: 240px;
  overflow: hidden;
}
/* 校内新闻人物合影居多，采用 center 22% 上偏焦裁切避免切掉人物头部 */
.mod-hero-media img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center 22%;
  display: block;
}
.mod-hero-overlay {
  height: 100%;
  padding: 24px;
  color: #fff;
  display: flex;
  flex-direction: column;
  justify-content: flex-end;
  gap: 6px;
}
.mod-hero-overlay strong { font-size: 28px; }
.mod-hero-content {
  padding: 24px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 12px;
}
.mod-hero-title {
  margin: 0;
  font-size: 25px;
  font-weight: 700;
  line-height: 1.36;
  letter-spacing: -0.01em;
}
.mod-hero-desc {
  margin: 0;
  font-size: 14.5px;
  color: var(--muted);
  line-height: 1.72;
}
.mod-hero-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}
.mod-foot-right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.mod-ribbon {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.mod-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
}
.mod-card {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: 18px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  cursor: pointer;
  transition: transform 0.16s ease, box-shadow 0.16s ease;
}
.mod-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 24px rgba(15, 29, 46, 0.08);
}
.mod-card-cover {
  height: 168px;
  overflow: hidden;
}
.mod-card-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: center 22%;
  display: block;
}
.mod-cover-text {
  height: 100%;
  padding: 14px 16px;
  color: #fff;
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  font-weight: 700;
}
.mod-card-body {
  padding: 16px;
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mod-card-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.mod-card-title {
  margin: 0;
  font-size: 16.5px;
  font-weight: 700;
  line-height: 1.45;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.mod-card-sum {
  margin: 0;
  font-size: 13.5px;
  line-height: 1.62;
  color: var(--muted);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.mod-card-foot {
  margin-top: auto;
  padding-top: 10px;
  border-top: 1px solid var(--border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

/* 视图 3 样式：极简高频情报台（Compact Workbench） */
.compact-page {
  display: grid;
  grid-template-columns: 260px minmax(0, 1fr);
  min-height: 100vh;
}
.cmp-rail {
  background: var(--surface-alt);
  border-right: 1px solid var(--border);
  padding: 18px 14px;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 20px;
}
.cmp-brand {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 18px;
}
.cmp-dot {
  width: 10px;
  height: 10px;
  border-radius: 3px;
  background: var(--accent);
}
.cmp-section-label {
  font-size: 11px;
  color: var(--muted);
  letter-spacing: 0.08em;
  padding: 0 8px;
  margin: 14px 0 6px;
}
.cmp-nav {
  display: grid;
  gap: 2px;
}
.cmp-nav button {
  border: none;
  background: transparent;
  padding: 8px 10px;
  border-radius: 7px;
  display: flex;
  justify-content: space-between;
  font-size: 13.5px;
  color: var(--text);
}
.cmp-nav button.active {
  background: var(--accent-bg);
  color: var(--accent-text);
  font-weight: 600;
}
.cmp-sources {
  display: grid;
  gap: 6px;
  padding: 0 8px;
  font-size: 12px;
}
.cmp-src-row {
  display: flex;
  justify-content: space-between;
  gap: 8px;
}
.cmp-src-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cmp-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  max-width: 100%;
  overflow-x: hidden;
}
.cmp-cmdbar {
  padding: 12px 20px;
  border-bottom: 1px solid var(--border);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.cmp-search {
  flex: 1;
  min-width: 220px;
  display: flex;
  align-items: center;
  gap: 8px;
}
.cmp-slash {
  color: var(--accent);
  font-weight: 700;
}
.cmp-search input {
  border: none;
  background: transparent;
  outline: none;
  font-size: 13px;
  flex: 1;
}
.cmp-stats {
  padding: 8px 20px;
  background: var(--surface-alt);
  border-bottom: 1px solid var(--border);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px;
  font-size: 12px;
  color: var(--muted);
}
.cmp-stats strong { color: var(--text); }
.cmp-rows {
  display: flex;
  flex-direction: column;
  min-width: 0;
  max-width: 100%;
}
.cmp-row {
  padding: 12px 20px;
  border-bottom: 1px solid var(--border);
  display: flex;
  align-items: flex-start;
  gap: 12px;
  cursor: pointer;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
}
.cmp-row:hover {
  background: var(--surface-alt);
}
.cmp-idx {
  font-size: 12px;
  color: var(--muted);
  padding-top: 2px;
  width: 26px;
  flex-shrink: 0;
}
.cmp-row-body {
  flex: 1;
  min-width: 0;
}
.cmp-row-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.cmp-row-title {
  font-size: 15px;
  line-height: 1.45;
  font-weight: 600;
}
.cmp-merge {
  font-size: 12px;
  color: var(--accent);
  font-weight: 600;
}
.cmp-row-sub {
  font-size: 13px;
  line-height: 1.55;
  color: var(--muted);
  margin-top: 4px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.cmp-row-right {
  text-align: right;
  font-size: 12px;
  color: var(--muted);
  flex-shrink: 0;
}
.cmp-skel {
  padding: 16px 20px;
  display: grid;
  gap: 10px;
}

/* 活跃筛选标签条、空态插画与报刊副头条细节 */
.active-filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 9px 14px;
  margin-bottom: 16px;
  background: var(--surface-alt);
  border: 1px solid var(--border);
  border-radius: var(--radius);
}
.filter-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 12px;
  transition: border-color 0.14s ease, color 0.14s ease;
}
.filter-chip:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.filter-chip span { font-weight: 700; opacity: 0.72; }
.chip-export {
  margin-left: auto;
  font-size: 12px;
  color: var(--accent);
  font-weight: 600;
}
.chip-export:hover { text-decoration: underline; }

.empty-svg {
  width: 56px;
  height: 56px;
  margin: 0 auto 10px;
  display: block;
}
.empty-actions {
  display: flex;
  justify-content: center;
  gap: 10px;
  margin-top: 12px;
}

.mod-card, .mod-hero {
  transition: transform 0.18s ease, box-shadow 0.18s ease, border-color 0.18s ease;
}
.mod-card:hover, .mod-hero:hover {
  transform: translateY(-2px);
  box-shadow: 0 10px 24px rgba(0, 0, 0, 0.08);
  border-color: var(--accent);
}

.ed-plate img {
  object-position: center 22%;
}
.ed-sub-stories {
  margin-top: 22px;
}
.ed-sub-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 18px;
}
.ed-sub-card {
  display: flex;
  flex-direction: column;
  padding-right: 16px;
  border-right: 1px dotted var(--border);
  cursor: pointer;
}
.ed-sub-card:last-child {
  padding-right: 0;
  border-right: none;
}
.ed-sub-card .ed-wire-tags {
  margin-top: auto;
}
.ed-sub-title {
  margin: 4px 0 6px;
  font-size: 16px;
  font-weight: 700;
  line-height: 1.42;
}
.ed-sub-card:hover .ed-sub-title {
  color: var(--accent);
}

/* 响应式断点适配（平板 <= 1024px / 移动端 <= 640px） */
@media (max-width: 1024px) {
  .ed-grid { grid-template-columns: 1fr; gap: 24px; }
  .ed-col-lead, .ed-col-wire, .ed-col-almanac {
    padding: 0;
    border-right: none;
  }
  .ed-more-grid,
  .ed-more-grid.is-cols-4 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .mod-hero { grid-template-columns: 1fr; }
  .mod-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .compact-page { grid-template-columns: 1fr; }
  .cmp-rail { border-right: none; border-bottom: 1px solid var(--border); }
}

@media (max-width: 640px) {
  .editorial-page, .mod-container { padding: 14px; }
  .ed-brand { font-size: 32px; }
  .ed-lead-title { font-size: 22px; }
  .ed-sub-grid { grid-template-columns: 1fr; }
  .ed-sub-card { padding-right: 0; border-right: none; padding-bottom: 14px; border-bottom: 1px dotted var(--border); }
  .ed-sub-card:last-child { padding-bottom: 0; border-bottom: none; }
  .ed-more-grid,
  .ed-more-grid.is-cols-2,
  .ed-more-grid.is-cols-4 { grid-template-columns: 1fr; }
  .mod-grid { grid-template-columns: 1fr; }
}
</style>
