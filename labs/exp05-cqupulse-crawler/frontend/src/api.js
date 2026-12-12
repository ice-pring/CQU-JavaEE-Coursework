/**
 * CQU Pulse 前端共享状态与网络层：统一封装 Fetch（自动注入 X-Client-Id / CSRF 防护）、
 * 会话 RBAC 状态（authState）、首页跨路由缓存（feedState）与 View Transitions 主题引擎。
 */
import { reactive, nextTick } from 'vue'

// LocalStorage 持久化键名
const CLIENT_KEY = 'cqupulse_client_id'
const SKIN_KEY = 'cqupulse_skin'
const MODE_KEY = 'cqupulse_mode'
const READER_KEY = 'cqupulse_reader_prefs'

/** 获取或初始化匿名访客 ID（随 X-Client-Id 发送，支持访客收藏及登录后自动归并）。 */
function getOrCreateClientId() {
  let id = localStorage.getItem(CLIENT_KEY)
  if (!id) {
    id = 'reader-' + Math.random().toString(36).slice(2, 10) + Date.now().toString(36)
    localStorage.setItem(CLIENT_KEY, id)
  }
  return id
}

/** 读取阅读器排版与朗读偏好，解析失败回退默认值。 */
function loadReaderPrefs() {
  const defaults = {
    fontSize: 16,      // 14 | 16 | 18 | 20 | 22
    lineHeight: 1.85,  // 1.65 | 1.85 | 2.15
    width: 780,        // 680 | 780 | 980
    fontFamily: 'sans',// 'sans' | 'serif'
    paper: 'auto',     // 'auto' | 'warm' | 'green' | 'night'
    speechRate: 1.0,   // 0.8 | 1.0 | 1.25 | 1.5
  }
  try {
    const saved = JSON.parse(localStorage.getItem(READER_KEY) || '{}')
    return { ...defaults, ...saved }
  } catch {
    return defaults
  }
}

/** 浏览器会话复用的匿名客户端 ID（随 X-Client-Id 请求头透传）。 */
export const clientId = getOrCreateClientId()

// 主题皮肤与明暗模式

/** 全局界面外观响应式状态。 */
export const uiPrefs = reactive({
  skin: localStorage.getItem(SKIN_KEY) || 'editorial', // 'editorial' | 'modern' | 'compact'
  mode: localStorage.getItem(MODE_KEY) || 'system',    // 'system' | 'light' | 'dark'
})

const systemDarkQuery = typeof window !== 'undefined' && window.matchMedia
  ? window.matchMedia('(prefers-color-scheme: dark)')
  : null

/** 将 uiPrefs.mode 解析为最终生效的明暗模式（'light' | 'dark'），system 跟随系统偏好。 */
export function resolvedMode() {
  if (uiPrefs.mode === 'system') {
    return systemDarkQuery && systemDarkQuery.matches ? 'dark' : 'light'
  }
  return uiPrefs.mode
}

// 阅读器偏好与本地已读历史

/** 文章详情页共用的响应式排版、护眼纸色及语音语速偏好。 */
export const readerPrefs = reactive(loadReaderPrefs())

/** 持久化阅读器排版与朗读偏好至 localStorage。 */
export function saveReaderPrefs() {
  localStorage.setItem(READER_KEY, JSON.stringify({
    fontSize: readerPrefs.fontSize,
    lineHeight: readerPrefs.lineHeight,
    width: readerPrefs.width,
    fontFamily: readerPrefs.fontFamily,
    paper: readerPrefs.paper,
    speechRate: readerPrefs.speechRate,
  }))
}

const PAGE_SIZE_KEY = 'cqupulse_page_size'
const READ_IDS_KEY = 'cqupulse_read_ids'

/** 读取本地已读文章 ID（按最近阅读倒序，LRU 上限 200 条）。 */
function loadReadIds() {
  try {
    const arr = JSON.parse(localStorage.getItem(READ_IDS_KEY) || '[]')
    return Array.isArray(arr) ? arr.map(Number).filter(Boolean).slice(0, 200) : []
  } catch {
    return []
  }
}

/** 供首页卡片实时渲染“已读”徽标与标题降权样式。 */
export const readState = reactive({
  ids: loadReadIds(),
})

/** 标记文章已读并置顶（去重且维持 200 条上限）。 */
export function markArticleRead(id) {
  const num = Number(id)
  if (!num) return
  const next = [num, ...readState.ids.filter((x) => x !== num)].slice(0, 200)
  readState.ids = next
  localStorage.setItem(READ_IDS_KEY, JSON.stringify(next))
}

/** 判断文章是否已在当前浏览器阅读过。 */
export function isArticleRead(id) {
  return readState.ids.includes(Number(id))
}

/** 清空本地已读历史。 */
export function clearReadHistoryLocal() {
  readState.ids = []
  localStorage.removeItem(READ_IDS_KEY)
}

// 首页资讯流状态与 SWR 缓存

/** 读取持久化分页条数，仅允许白名单档位（10 / 15 / 25）。 */
function loadPageSize() {
  const n = Number(localStorage.getItem(PAGE_SIZE_KEY))
  return [10, 15, 25].includes(n) ? n : 10
}

/**
 * 首页跨路由共享状态：除筛选分页外，维护详情页上下篇序列（lastArticleIds）、
 * 离开前滚动偏移（scrollY / restoreScroll）与 SWR 内存缓存，
 * 确保从详情页返回时首帧即可渲染出完整页面高度，避免滚动定位失效。
 */
export const feedState = reactive({
  query: '',
  channel: '全部',
  host: 'ALL',
  sort: 'latest',
  onlyAttachments: false,
  onlyEvents: false,
  onlyBookmarked: false,
  page: 1,
  size: loadPageSize(),
  lastArticleIds: [],
  scrollY: 0,
  restoreScroll: false,
  cachedKey: '',
  cachedFeed: null,
  cachedHighlights: null,
  cachedSources: null,
})

/** 切换分页条数（白名单 10 / 15 / 25），重置页码与滚动恢复标记并持久化。 */
export function setPageSize(size) {
  const safe = [10, 15, 25].includes(Number(size)) ? Number(size) : 10
  feedState.size = safe
  feedState.page = 1
  feedState.scrollY = 0
  feedState.restoreScroll = false
  localStorage.setItem(PAGE_SIZE_KEY, String(safe))
}

/** 重置首页全部筛选条件并回到第一页顶部。 */
export function resetFeedFilters() {
  feedState.query = ''
  feedState.channel = '全部'
  feedState.host = 'ALL'
  feedState.sort = 'latest'
  feedState.onlyAttachments = false
  feedState.onlyEvents = false
  feedState.onlyBookmarked = false
  feedState.page = 1
  feedState.scrollY = 0
  feedState.restoreScroll = false
}

// View Transitions 皮肤与明暗切换

/** 检测系统“减弱动态效果”无障碍偏好，开启时跳过过渡动画。 */
function prefersReducedMotion() {
  return typeof window !== 'undefined' &&
    window.matchMedia &&
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
}

/**
 * 切换布局皮肤（editorial / modern / compact）；支持 View Transitions API 且未开启减弱动效时
 * 通过 html[data-vt="skin"] 驱动共享元素与视图平滑过渡，否则降级同步切换。
 */
export function setSkin(skin) {
  if (!skin || uiPrefs.skin === skin) return
  const commit = () => {
    uiPrefs.skin = skin
    localStorage.setItem(SKIN_KEY, skin)
    applyThemeAttributes()
  }
  if (typeof document === 'undefined' || !document.startViewTransition || prefersReducedMotion()) {
    commit()
    return
  }
  const root = document.documentElement
  root.dataset.vt = 'skin'
  try {
    const vt = document.startViewTransition(async () => {
      commit()
      // 等待 Vue 完成新皮肤模板 DOM 重排，确保 View Transition 捕获准确的新快照
      await nextTick()
    })
    vt.finished.finally(() => {
      if (root.dataset.vt === 'skin') delete root.dataset.vt
    }).catch(() => {})
  } catch {
    delete root.dataset.vt
    commit()
  }
}

/**
 * 切换明暗色彩模式（system / light / dark）；实际解析明暗变化时，
 * 以点击坐标 (x, y) 为圆心、视口最远顶点距离 maxR 为半径执行 ::view-transition-new(root) 圆形扩散；
 * 解析结果未变（如系统浅色时从 system 切至 light）则静默更新。
 * @param {MouseEvent} [ev] 可选点击事件，用于定位圆形扩散圆心
 */
export function setMode(mode, ev) {
  if (!mode || uiPrefs.mode === mode) return
  const prevResolved = resolvedMode()
  const commit = () => {
    uiPrefs.mode = mode
    localStorage.setItem(MODE_KEY, mode)
    applyThemeAttributes()
  }
  const nextResolved = mode === 'system'
    ? (systemDarkQuery && systemDarkQuery.matches ? 'dark' : 'light')
    : mode

  if (
    prevResolved === nextResolved ||
    typeof document === 'undefined' ||
    !document.startViewTransition ||
    prefersReducedMotion()
  ) {
    commit()
    return
  }

  const root = document.documentElement
  // 无有效点击坐标（如键盘触发）时回退至顶部中央
  const x = typeof ev?.clientX === 'number' && ev.clientX > 0 ? ev.clientX : window.innerWidth / 2
  const y = typeof ev?.clientY === 'number' && ev.clientY > 0 ? ev.clientY : 40
  // 圆心到视口四角的最大欧氏距离，保证扩散结束完全覆盖屏幕
  const maxR = Math.hypot(
    Math.max(x, window.innerWidth - x),
    Math.max(y, window.innerHeight - y)
  )

  root.dataset.vt = 'mode'
  try {
    const vt = document.startViewTransition(async () => {
      commit()
      await nextTick()
    })
    // 快照就绪后通过 Web Animations API 对新视图伪元素施加圆形 clip-path 动画
    vt.ready.then(() => {
      root.animate(
        {
          clipPath: [
            `circle(0px at ${x}px ${y}px)`,
            `circle(${Math.ceil(maxR)}px at ${x}px ${y}px)`,
          ],
        },
        {
          duration: 360,
          easing: 'cubic-bezier(0.22, 1, 0.36, 1)',
          pseudoElement: '::view-transition-new(root)',
        }
      )
    }).catch(() => {})
    vt.finished.finally(() => {
      if (root.dataset.vt === 'mode') delete root.dataset.vt
    }).catch(() => {})
  } catch {
    delete root.dataset.vt
    commit()
  }
}

/** 将皮肤与解析后的明暗模式写入 <html> data 属性，驱动 styles.css 设计令牌矩阵。 */
export function applyThemeAttributes() {
  document.documentElement.dataset.skin = uiPrefs.skin
  document.documentElement.dataset.mode = resolvedMode()
}

// 监听系统深色模式实时变更（兼容旧版 Safari 的 addListener）
if (systemDarkQuery) {
  const onSystemThemeChange = () => {
    if (uiPrefs.mode === 'system') applyThemeAttributes()
  }
  if (systemDarkQuery.addEventListener) {
    systemDarkQuery.addEventListener('change', onSystemThemeChange)
  } else if (systemDarkQuery.addListener) {
    systemDarkQuery.addListener(onSystemThemeChange)
  }
}

// 会话认证与统一 Fetch 封装

/** 全局认证与 RBAC 权限状态（ADMIN / READER / 访客）。 */
export const authState = reactive({
  loaded: false,
  authenticated: false,
  username: '',
  displayName: '',
  role: '',
  unreadAlerts: 0,
  csrfHeader: 'X-CSRF-TOKEN',
  csrfToken: '',
})

/** 按状态码与 Content-Type 解析响应体（204 返回 null）。 */
async function parseBody(res) {
  const ct = res.headers.get('content-type') || ''
  if (res.status === 204) return null
  if (ct.includes('application/json')) return res.json()
  return res.text()
}

/**
 * 统一后端 REST API 封装：自动附加 X-Client-Id 与同源 Cookie、序列化非 FormData JSON 体、
 * 对非 GET/HEAD 写请求惰性补齐 Spring Security CSRF 令牌；
 * 遇 403 CSRF_INVALID 时自动刷新会话令牌并抛出带 status / code / data 的错误。
 * @param {RequestInit & {body?: any}} [options={}]
 * @throws {Error & {status?: number, code?: string, data?: any}}
 */
export async function apiRequest(path, options = {}) {
  const method = (options.method || 'GET').toUpperCase()
  const headers = {
    'X-Client-Id': clientId,
    ...(options.headers || {}),
  }
  let body = options.body
  if (body && typeof body === 'object' && !(body instanceof FormData)) {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  // 写请求缺少 CSRF 令牌时先拉取会话；过期令牌由服务端拒绝后再刷新
  if (method !== 'GET' && method !== 'HEAD') {
    if (!authState.csrfToken) {
      await fetchSession()
    }
    if (authState.csrfToken) {
      headers[authState.csrfHeader || 'X-CSRF-TOKEN'] = authState.csrfToken
    }
  }
  const res = await fetch(path, {
    method,
    headers,
    body,
    credentials: 'same-origin',
  })
  const data = await parseBody(res)
  if (!res.ok) {
    const err = new Error(data?.message || `请求失败 (${res.status})`)
    err.status = res.status
    err.code = data?.code || 'HTTP_ERROR'
    err.data = data
    // 令牌过期或会话重建触发 CSRF 失败时主动刷新令牌，便于重试
    if (res.status === 403 && err.code === 'CSRF_INVALID') {
      await fetchSession()
    }
    throw err
  }
  return data
}

/** 将后端会话载荷同步至 authState。 */
function applySessionData(data) {
  authState.loaded = true
  authState.authenticated = Boolean(data.authenticated)
  authState.username = data.username || ''
  authState.displayName = data.displayName || data.username || ''
  authState.role = data.role || ''
  authState.unreadAlerts = Number(data.unreadAlerts || 0)
  if (data.csrfHeader) authState.csrfHeader = data.csrfHeader
  if (data.csrfToken) authState.csrfToken = data.csrfToken
}

/** 拉取当前会话态（认证状态、角色、未读提醒与最新 CSRF 令牌）。 */
export async function fetchSession() {
  const data = await apiRequest('/api/auth/session')
  applySessionData(data)
  return data
}

/** 账号密码登录（兼容 ADMIN / READER），携带 X-Client-Id 由后端自动归并访客收藏。 */
export async function loginAdmin(username, password) {
  if (!authState.csrfToken) await fetchSession()
  const data = await apiRequest('/api/auth/login', {
    method: 'POST',
    body: { username, password },
  })
  applySessionData(data)
  return data
}

/** 注册读者账户并自动登录，透传 X-Client-Id 迁移访客收藏。 */
export async function registerReader(username, displayName, password) {
  if (!authState.csrfToken) await fetchSession()
  const data = await apiRequest('/api/auth/register', {
    method: 'POST',
    body: { username, displayName, password },
  })
  applySessionData(data)
  return data
}

/** 注销当前会话；即使服务端会话已失效也在 finally 清理本地认证态并重拉匿名 CSRF 令牌。 */
export async function logoutAdmin() {
  try {
    await apiRequest('/api/auth/logout', { method: 'POST' })
  } catch {
    // 即使会话已失效也继续清理本地认证状态
  } finally {
    authState.authenticated = false
    authState.username = ''
    authState.displayName = ''
    authState.role = ''
    authState.unreadAlerts = 0
    await fetchSession().catch(() => {})
  }
}
