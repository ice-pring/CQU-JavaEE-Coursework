<script setup>
/**
 * 读者个人阅读空间视图（ReaderSpace）。
 * 未登录时提供登录与新读者注册（含 5 项口令实时校验）；登录后管理阅读画像、订阅雷达、云端收藏、笔记与足迹。
 */
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { apiRequest, authState, fetchSession, loginAdmin, registerReader, logoutAdmin, feedState } from './api.js'
import StyleSwitcher from './StyleSwitcher.vue'
import AppFooter from './AppFooter.vue'

const router = useRouter()

// 登录 / 注册表单与口令校验
// 认证模式：'login' | 'register'
const authTab = ref('login')
const username = ref('')
const displayName = ref('')
const password = ref('')
const showPwd = ref(false)
const authError = ref('')
const authBusy = ref(false)

// 常见弱口令黑名单（与后端密码策略校验器保持一致）
const WEAK_PWDS = new Set([
  '12345678', '123456789', 'password', 'password1', 'qwerty123',
  'abc12345', 'admin123', 'admin1234', 'cqu12345', '11111111', '00000000',
])

// 实时校验 5 项注册口令规则：8~64 位、无空白、字符类别≥3、不含账号子串、非弱口令
const pwdChecks = computed(() => {
  const p = password.value || ''
  const u = (username.value || '').trim().toLowerCase()
  const hasLen = p.length >= 8 && p.length <= 64
  const noSpace = p.length > 0 && !/\s/.test(p)
  const kinds = [/[A-Z]/.test(p), /[a-z]/.test(p), /\d/.test(p), /[^A-Za-z0-9]/.test(p)].filter(Boolean).length
  const notContainUser = !u || !p.toLowerCase().includes(u)
  const notWeak = p.length > 0 && !WEAK_PWDS.has(p.toLowerCase())
  return {
    hasLen,
    noSpace,
    has3Kinds: kinds >= 3,
    notContainUser,
    notWeak,
    valid: hasLen && noSpace && kinds >= 3 && notContainUser && notWeak,
  }
})

// 读者工作台与订阅雷达状态
// 工作台页签：'alerts' | 'bookmarks' | 'notes' | 'history'
const activeTab = ref('alerts')
const summary = ref({ bookmarks: 0, subscriptions: 0, unreadAlerts: 0, notes: 0, history: 0 })
const subscriptions = ref([])
const alerts = ref([])
const bookmarks = ref([])
const notes = ref([])
const history = ref([])

const newKeyword = ref('')
const newChannel = ref('全部')
const subMsg = ref('')
const channels = ['全部', '综合新闻', '科研动态', '教学科研', '学术预告', '通知公告', '校园生活']
const presetKeywords = ['人工智能', '讲座', '科研', '本科生', '虎溪', '学术']

function quickSubscribe(kw) {
  newKeyword.value = kw
  addSubscription()
}

// 认证提交与会话登出

/** 提交登录或注册，成功后清空明文凭据并加载工作台 */
async function submitAuth() {
  authBusy.value = true
  authError.value = ''
  try {
    if (authTab.value === 'login') {
      await loginAdmin(username.value, password.value)
    } else {
      await registerReader(username.value, displayName.value, password.value)
    }
    username.value = ''
    displayName.value = ''
    password.value = ''
    showPwd.value = false
    await loadWorkspace()
  } catch (e) {
    authError.value = e.message || '操作失败'
  } finally {
    authBusy.value = false
  }
}

// 演示快捷登录入口（预置读者/管理员凭据）
function quickDemo(u, p) {
  authTab.value = 'login'
  username.value = u
  password.value = p
  submitAuth()
}

const loggingOut = ref(false)

/** 注销当前会话并清空表单明文状态 */
async function doLogout() {
  loggingOut.value = true
  try {
    await logoutAdmin()
    username.value = ''
    displayName.value = ''
    password.value = ''
    showPwd.value = false
    authError.value = ''
  } finally {
    loggingOut.value = false
  }
}

// 个人空间数据拉取与互动操作

/** 并发拉取工作台 6 组云端数据，并同步顶栏 authState.unreadAlerts 未读角标 */
async function loadWorkspace() {
  if (!authState.authenticated) return
  const [sum, subs, als, bks, nts, hist] = await Promise.all([
    apiRequest('/api/reader/summary'),
    apiRequest('/api/reader/subscriptions'),
    apiRequest('/api/reader/alerts'),
    apiRequest('/api/articles?onlyBookmarked=true&size=30'),
    apiRequest('/api/reader/notes'),
    apiRequest('/api/reader/history'),
  ])
  summary.value = sum
  authState.unreadAlerts = Number(sum.unreadAlerts || 0)
  subscriptions.value = subs
  alerts.value = als
  bookmarks.value = bks.items || []
  notes.value = nts
  history.value = hist
}

/** 新增关键词订阅（后端同步回溯匹配存量文章并返回命中数） */
async function addSubscription() {
  subMsg.value = ''
  if (!newKeyword.value.trim()) return
  try {
    const res = await apiRequest('/api/reader/subscriptions', {
      method: 'POST',
      body: { keyword: newKeyword.value.trim(), channel: newChannel.value },
    })
    newKeyword.value = ''
    subMsg.value = `已订阅「${res.keyword}」，立即匹配到 ${res.matchedCount} 篇校内相关新闻！`
    await loadWorkspace()
  } catch (e) {
    subMsg.value = e.message
  }
}

/** 取消指定关键词订阅并刷新工作台 */
async function removeSub(id) {
  await apiRequest(`/api/reader/subscriptions/${id}`, { method: 'DELETE' })
  await loadWorkspace()
}

/** 若提醒未读则先标记已读并乐观递减全局未读角标，再跳转详情页 */
async function openAlert(al) {
  if (!al.read) {
    await apiRequest(`/api/reader/alerts/${al.id}/read`, { method: 'POST' })
    authState.unreadAlerts = Math.max(0, authState.unreadAlerts - 1)
  }
  router.push(`/articles/${al.articleId}`)
}

/** 批量标记全部未读提醒为已读 */
async function markAllRead() {
  await apiRequest('/api/reader/alerts/read-all', { method: 'POST' })
  await loadWorkspace()
}

/** 清空云端阅读足迹 */
async function clearReadingHistory() {
  if (!history.value.length) return
  await apiRequest('/api/reader/history', { method: 'DELETE' })
  await loadWorkspace()
}

/** 通过 PUT 空内容契约删除笔记，阻止冒泡以免误触卡片跳转 */
async function deleteNote(articleId, ev) {
  if (ev) ev.stopPropagation()
  await apiRequest(`/api/reader/notes/${articleId}`, { method: 'PUT', body: { content: '' } })
  if (editingNoteArticleId.value === articleId) editingNoteArticleId.value = null
  await loadWorkspace()
}

// 笔记就地编辑
const editingNoteArticleId = ref(null)
const editingNoteText = ref('')
const noteSaveBusy = ref(false)

/** 开启卡片内就地编辑，阻止事件冒泡防跳转 */
function startEditNote(note, ev) {
  if (ev) ev.stopPropagation()
  editingNoteArticleId.value = note.articleId
  editingNoteText.value = note.content || ''
}

/** 提交就地修改后的笔记并刷新列表 */
async function saveInlineNote(articleId, ev) {
  if (ev) ev.stopPropagation()
  noteSaveBusy.value = true
  try {
    await apiRequest(`/api/reader/notes/${articleId}`, {
      method: 'PUT',
      body: { content: editingNoteText.value },
    })
    editingNoteArticleId.value = null
    await loadWorkspace()
  } finally {
    noteSaveBusy.value = false
  }
}

// 个人阅读画像与 Markdown 导出

// 个人兴趣频道 Top 5：按“阅读历史 ×1 + 云端收藏 ×2”加权计算占比
const channelBreakdown = computed(() => {
  const freq = {}
  for (const h of history.value) freq[h.channel] = (freq[h.channel] || 0) + 1
  for (const b of bookmarks.value) freq[b.channel] = (freq[b.channel] || 0) + 2
  const entries = Object.entries(freq).sort((a, b) => b[1] - a[1])
  const total = entries.reduce((acc, [, v]) => acc + v, 0)
  if (!total) return []
  return entries.slice(0, 5).map(([name, weight]) => ({
    name,
    pct: Math.round((weight * 100) / total),
  }))
})

const topInterestChannel = computed(() =>
  channelBreakdown.value.length ? channelBreakdown.value[0].name : '待积累'
)

/** 点击画像胶囊回写全局 feedState 并跳转首页筛选 */
function jumpToChannel(ch) {
  feedState.channel = ch
  feedState.query = ''
  feedState.page = 1
  router.push('/')
}

/** 导出云端收藏清单为 Markdown 文件 */
function exportBookmarksMarkdown() {
  if (!bookmarks.value.length) return
  const today = new Date().toISOString().slice(0, 10)
  const lines = [
    `# CQU Pulse · ${authState.displayName} 的校园资讯收藏清单`,
    '',
    `> 导出日期：${today} · 共 ${bookmarks.value.length} 篇`,
    '',
  ]
  for (const b of bookmarks.value) {
    lines.push(`- **[${b.channel}] ${b.title}**（${b.sourceName} · ${fmt(b.publishedAt)}）`)
  }
  // 创建临时 Blob URL 触发本地下载并立即回收释放内存
  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `CQUPulse-我的收藏-${today}.md`
  link.click()
  URL.revokeObjectURL(url)
}

/** 按文章分节导出全部阅读笔记为 Markdown 文件 */
function exportAllNotesMarkdown() {
  if (!notes.value.length) return
  const today = new Date().toISOString().slice(0, 10)
  const lines = [
    `# CQU Pulse · ${authState.displayName} 的校园新闻阅读笔记`,
    '',
    `> 导出日期：${today} · 共 ${notes.value.length} 篇批注笔记`,
    '',
  ]
  for (const n of notes.value) {
    lines.push(`## ${n.title}`, '', `- **频道**：${n.channel} · **更新于**：${fmt(n.updatedAt)}`, '', n.content, '', '---', '')
  }
  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `CQUPulse-我的阅读笔记-${today}.md`
  link.click()
  URL.revokeObjectURL(url)
}

// 格式化 ISO 时间戳为 YYYY-MM-DD HH:mm
function fmt(dt) {
  return dt ? String(dt).replace('T', ' ').slice(0, 16) : ''
}

// 挂载时核验会话，已登录则加载工作台
onMounted(async () => {
  await fetchSession()
  if (authState.authenticated) {
    await loadWorkspace()
  }
})
</script>

<template>
  <div class="space-shell">
    <!-- 未登录态：可选登录 / 新读者注册卡片（含 5 项密码强度实时校验与演示快捷体验） -->
    <div v-if="!authState.authenticated" class="auth-center">
      <div class="auth-card">
        <div class="auth-top">
          <button class="btn" @click="router.push('/')">← 返回免登录畅读</button>
          <StyleSwitcher />
        </div>

        <h1 class="title-font auth-title">CQU Pulse · 读者个人空间</h1>
        <p class="muted-sm">
          新闻浏览始终免登录开放；登录或注册后可解锁 <strong>云端同步收藏</strong>、<strong>关键词订阅雷达</strong>（爬虫入库自动推送命中提醒）与 <strong>个人阅读笔记</strong>。
        </p>

        <div class="auth-tabs">
          <button :class="{ active: authTab === 'login' }" @click="authTab = 'login'">账号登录</button>
          <button :class="{ active: authTab === 'register' }" @click="authTab = 'register'">新读者注册</button>
        </div>

        <form class="auth-form" @submit.prevent="submitAuth">
          <label>
            <span>账号 / 学号</span>
            <input v-model="username" autocomplete="username" placeholder="请输入账号或学号（3~32位）" required />
          </label>
          <label v-if="authTab === 'register'">
            <span>显示昵称（选填）</span>
            <input v-model="displayName" placeholder="如：重大学子" />
          </label>
          <label>
            <span>登录密码</span>
            <div class="pwd-wrap">
              <input
                v-model="password"
                :type="showPwd ? 'text' : 'password'"
                :autocomplete="authTab === 'login' ? 'current-password' : 'new-password'"
                placeholder="8~64位，含大小写、数字、符号至少3类"
                required
              />
              <button type="button" class="pwd-eye" @click="showPwd = !showPwd">{{ showPwd ? '隐藏' : '显示' }}</button>
            </div>
            <!-- 注册模式下的 5 项口令安全规则实时反馈清单 -->
            <div v-if="authTab === 'register'" class="pwd-rules">
              <span :class="pwdChecks.hasLen ? 'rule-ok' : 'rule-pend'">{{ pwdChecks.hasLen ? '✓' : '○' }} 8~64位</span>
              <span :class="pwdChecks.has3Kinds ? 'rule-ok' : 'rule-pend'">{{ pwdChecks.has3Kinds ? '✓' : '○' }} 大小写/数字/符号≥3类</span>
              <span :class="pwdChecks.noSpace ? 'rule-ok' : 'rule-pend'">{{ pwdChecks.noSpace ? '✓' : '○' }} 无空格</span>
              <span :class="pwdChecks.notContainUser ? 'rule-ok' : 'rule-pend'">{{ pwdChecks.notContainUser ? '✓' : '○' }} 不含账号</span>
              <span :class="pwdChecks.notWeak ? 'rule-ok' : 'rule-pend'">{{ pwdChecks.notWeak ? '✓' : '○' }} 非弱口令</span>
            </div>
          </label>
          <div v-if="authError" class="status-err" style="font-size:13px">{{ authError }}</div>
          <button type="submit" class="btn btn-primary" :disabled="authBusy || (authTab === 'register' && !pwdChecks.valid)">
            {{ authBusy ? '提交中...' : (authTab === 'login' ? '登录我的阅读空间' : '注册并进入阅读空间') }}
          </button>
        </form>

        <!-- 演示账号快捷体验 -->
        <div class="quick-box">
          <span class="muted-xs">演示快捷体验：</span>
          <button class="btn" @click="quickDemo('20240001', 'Demo123!')">校园读者（苏晴）</button>
          <button class="btn" @click="quickDemo('admin', 'Demo123!')">平台管理员（admin）</button>
        </div>
      </div>
    </div>

    <!-- 已登录态：读者个人阅读空间主工作台 -->
    <div v-else class="space-main">
      <!-- 顶部身份栏：角色标识与站点导航（管理员额外显示爬虫控制台入口） -->
      <header class="sp-header">
        <div>
          <div class="sp-title-row">
            <h1 class="title-font sp-title">{{ authState.displayName }} 的阅读空间</h1>
            <span class="pill mono">{{ authState.role === 'ADMIN' ? 'ROLE_ADMIN' : 'ROLE_READER' }}</span>
          </div>
          <div class="muted-xs mono">账号：{{ authState.username }} · 匿名收藏已在登录时自动同步至云端</div>
        </div>
        <div class="sp-actions">
          <StyleSwitcher />
          <button class="btn" @click="router.push('/')">← 新闻主页</button>
          <button class="btn" @click="router.push('/insights')">📊 校园洞察</button>
          <button v-if="authState.role === 'ADMIN'" class="btn btn-primary" @click="router.push('/admin')">爬虫控制台</button>
          <button class="btn" :disabled="loggingOut" @click="doLogout">{{ loggingOut ? '退出中...' : '退出登录' }}</button>
        </div>
      </header>

      <!-- 个人阅读画像与偏好频道分布条（历史 ×1 + 收藏 ×2 加权计算） -->
      <section class="sp-stats-card">
        <div class="sp-stats-strip mono">
          <span>最关注频道：<strong class="sp-accent">{{ topInterestChannel }}</strong></span>
          <span>阅读足迹：<strong>{{ summary.history }}</strong> 篇</span>
          <span>云端收藏：<strong>{{ summary.bookmarks }}</strong> 篇</span>
          <span>批注笔记：<strong>{{ summary.notes }}</strong> 篇</span>
          <span>订阅规则：<strong>{{ summary.subscriptions }}</strong> 条</span>
        </div>
        <div v-if="channelBreakdown.length" class="sp-profile-bar">
          <span class="muted-xs">阅读画像：</span>
          <button
            v-for="cb in channelBreakdown"
            :key="cb.name"
            class="sp-prof-chip mono"
            @click="jumpToChannel(cb.name)"
            :title="`点击前往「${cb.name}」频道`"
          >
            {{ cb.name }} <strong>{{ cb.pct }}%</strong>
          </button>
        </div>
      </section>

      <!-- 工作台四大核心功能页签导航 -->
      <nav class="sp-tabs">
        <button :class="{ active: activeTab === 'alerts' }" @click="activeTab = 'alerts'">
          🔔 订阅雷达与提醒（未读 {{ summary.unreadAlerts }}）
        </button>
        <button :class="{ active: activeTab === 'bookmarks' }" @click="activeTab = 'bookmarks'">
          ★ 云端收藏（{{ summary.bookmarks }}）
        </button>
        <button :class="{ active: activeTab === 'notes' }" @click="activeTab = 'notes'">
          📝 我的笔记（{{ summary.notes }}）
        </button>
        <button :class="{ active: activeTab === 'history' }" @click="activeTab = 'history'">
          🕒 阅读历史（{{ summary.history }}）
        </button>
      </nav>

      <!-- 页签 1：关键词订阅雷达规则管理 + Observer 命中提醒列表 -->
      <section v-if="activeTab === 'alerts'" class="radar-grid">
        <div class="sp-panel">
          <div class="sp-panel-head"><strong>我的关键词订阅规则</strong></div>
          <form class="sub-form" @submit.prevent="addSubscription">
            <input v-model="newKeyword" placeholder="输入关键词，如：人工智能、讲座、奖学金" required />
            <select v-model="newChannel">
              <option v-for="ch in channels" :key="ch" :value="ch">{{ ch }}</option>
            </select>
            <button type="submit" class="btn btn-primary">添加订阅</button>
          </form>
          <div class="preset-subs">
            <span class="muted-xs">热门一键订阅：</span>
            <button v-for="kw in presetKeywords" :key="kw" type="button" class="preset-sub-btn" @click="quickSubscribe(kw)">+ {{ kw }}</button>
          </div>
          <div v-if="subMsg" class="sub-msg">{{ subMsg }}</div>

          <div v-if="!subscriptions.length" class="muted-sm">还没有订阅关键词。添加后，爬虫每次入库新新闻都会自动匹配并生成站内提醒。</div>
          <div v-else class="sub-chips">
            <div v-for="s in subscriptions" :key="s.id" class="sub-chip">
              <span><strong>{{ s.keyword }}</strong> <small class="muted-xs">({{ s.channel }})</small></span>
              <button class="del-btn" @click="removeSub(s.id)" title="取消订阅">✕</button>
            </div>
          </div>
        </div>

        <div class="sp-panel">
          <div class="sp-panel-head">
            <strong>订阅命中提醒</strong>
            <button v-if="summary.unreadAlerts > 0" class="btn" @click="markAllRead">全部标为已读</button>
          </div>
          <div v-if="!alerts.length" class="muted-sm">暂无命中提醒，试试在左侧订阅「学术」「讲座」「创新」或「研究」。</div>
          <div v-else class="item-list">
            <div v-for="al in alerts" :key="al.id" class="list-row" :class="{ unread: !al.read }" @click="openAlert(al)">
              <div class="row-top">
                <span class="pill">命中：{{ al.matchedKeyword }}</span>
                <span class="pill pill-muted">{{ al.channel }}</span>
                <span v-if="!al.read" class="pill pill-secondary">未读</span>
                <span class="mono muted-xs">{{ fmt(al.createdAt) }}</span>
              </div>
              <div class="row-title">{{ al.title }}</div>
            </div>
          </div>
        </div>
      </section>

      <!-- 页签 2：云端同步收藏夹与 Markdown 清单导出 -->
      <section v-else-if="activeTab === 'bookmarks'" class="sp-panel">
        <div class="sp-panel-head">
          <strong>我的云端收藏（{{ bookmarks.length }} 篇）</strong>
          <button v-if="bookmarks.length" class="btn btn-secondary" @click="exportBookmarksMarkdown">⬇ 导出收藏清单 (Markdown)</button>
        </div>
        <div v-if="!bookmarks.length" class="muted-sm">还没有收藏任何新闻。在新闻页点 ☆ 即可同步到云端。</div>
        <div v-else class="item-list">
          <div v-for="b in bookmarks" :key="b.id" class="list-row" @click="router.push(`/articles/${b.id}`)">
            <div class="row-top">
              <span class="pill">{{ b.channel }}</span>
              <span class="muted-xs">{{ b.sourceName }}</span>
              <span class="mono muted-xs">{{ fmt(b.publishedAt) }}</span>
            </div>
            <div class="row-title">{{ b.title }}</div>
          </div>
        </div>
      </section>

      <!-- 页签 3：划词批注与阅读笔记（支持就地编辑、删除及全量 Markdown 导出） -->
      <section v-else-if="activeTab === 'notes'" class="sp-panel">
        <div class="sp-panel-head">
          <strong>我的文章批注与摘录（{{ notes.length }} 篇）</strong>
          <button v-if="notes.length" class="btn btn-secondary" @click="exportAllNotesMarkdown">⬇ 导出全部笔记 (Markdown)</button>
        </div>
        <div v-if="!notes.length" class="muted-sm">还没有写过阅读笔记。打开任意新闻页拉到底部即可写下摘录与思考。</div>
        <div v-else class="item-list">
          <div v-for="n in notes" :key="n.id" class="list-row" @click="editingNoteArticleId === n.articleId ? null : router.push(`/articles/${n.articleId}`)">
            <div class="row-top">
              <span class="pill">{{ n.channel }}</span>
              <span class="mono muted-xs">更新于 {{ fmt(n.updatedAt) }}</span>
              <div style="margin-left:auto;display:flex;gap:6px">
                <button class="del-btn" title="就地编辑笔记" @click="startEditNote(n, $event)">✎</button>
                <button class="del-btn" title="删除此条笔记" @click="deleteNote(n.articleId, $event)">🗑</button>
              </div>
            </div>
            <div class="row-title">{{ n.title }}</div>
            <!-- 就地编辑态（@click.stop 避免触发整行跳转） -->
            <div v-if="editingNoteArticleId === n.articleId" class="inline-note-edit" @click.stop>
              <textarea v-model="editingNoteText" rows="3" class="inline-note-area"></textarea>
              <div class="inline-note-btns">
                <button class="btn btn-primary" :disabled="noteSaveBusy" @click="saveInlineNote(n.articleId, $event)">
                  {{ noteSaveBusy ? '保存中...' : '保存修改' }}
                </button>
                <button class="btn" @click="editingNoteArticleId = null">取消</button>
              </div>
            </div>
            <div v-else class="note-preview">{{ n.content }}</div>
          </div>
        </div>
      </section>

      <!-- 页签 4：云端阅读历史足迹与一键清空 -->
      <section v-else class="sp-panel">
        <div class="sp-panel-head">
          <strong>最近阅读足迹（{{ history.length }} 篇）</strong>
          <button v-if="history.length" class="btn" @click="clearReadingHistory">🗑 清空阅读历史</button>
        </div>
        <div v-if="!history.length" class="muted-sm">暂无阅读历史，去主页点开几篇校内新闻看看吧。</div>
        <div v-else class="item-list">
          <div v-for="h in history" :key="h.articleId" class="list-row" @click="router.push(`/articles/${h.articleId}`)">
            <div class="row-top">
              <span class="pill">{{ h.channel }}</span>
              <span class="muted-xs">{{ h.sourceName }}</span>
              <span class="mono muted-xs">最近阅读：{{ fmt(h.viewedAt) }}</span>
            </div>
            <div class="row-title">{{ h.title }}</div>
          </div>
        </div>
      </section>
    </div>

    <AppFooter />
  </div>
</template>

<style scoped>
/* 页面外框与通用辅助类 */
.space-shell {
  min-height: 100vh;
  max-width: 1180px;
  margin: 0 auto;
  padding: 20px 24px 48px;
}
.muted-sm { font-size: 13px; color: var(--muted); }
.muted-xs { font-size: 12px; color: var(--muted); }

/* 热门预设订阅与个人阅读画像条 */
.preset-subs {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.preset-sub-btn {
  border: 1px dashed var(--border);
  background: var(--surface-alt);
  color: var(--text);
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 12px;
  transition: border-color 0.14s ease, color 0.14s ease;
}
.preset-sub-btn:hover {
  border-color: var(--accent);
  color: var(--accent);
}
.sp-stats-card {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 12px 16px;
  display: grid;
  gap: 8px;
}
.sp-stats-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 20px;
  font-size: 12.5px;
  color: var(--muted);
}
.sp-stats-strip strong { color: var(--text); }
.sp-accent { color: var(--accent) !important; }
.sp-profile-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  padding-top: 8px;
  border-top: 1px dotted var(--border);
}
.sp-prof-chip {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  color: var(--text);
  border-radius: 999px;
  padding: 2px 10px;
  font-size: 11.5px;
}
.sp-prof-chip:hover {
  border-color: var(--accent);
  color: var(--accent);
}

/* 笔记就地编辑区 */
.inline-note-edit { display: grid; gap: 8px; margin-top: 4px; }
.inline-note-area {
  width: 100%;
  padding: 8px 10px;
  border: 1px solid var(--accent);
  background: var(--bg);
  color: var(--text);
  border-radius: var(--radius);
  font-size: 13px;
  line-height: 1.55;
  resize: vertical;
}
.inline-note-btns { display: flex; gap: 8px; }

/* 未登录认证卡片与密码规则指示 */
.auth-center {
  min-height: 82vh;
  display: grid;
  place-items: center;
}
.auth-card {
  width: min(490px, 100%);
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 24px;
  display: grid;
  gap: 14px;
}
.auth-top {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 10px;
}
.auth-title { margin: 4px 0 0; font-size: 22px; }
.auth-tabs {
  display: grid;
  grid-template-columns: 1fr 1fr;
  background: var(--surface-alt);
  border: 1px solid var(--border);
  border-radius: 9px;
  padding: 3px;
}
.auth-tabs button {
  border: none;
  background: transparent;
  padding: 7px;
  font-size: 13px;
  color: var(--muted);
  border-radius: 6px;
  font-weight: 500;
}
.auth-tabs button.active {
  background: var(--accent);
  color: #fff;
}
.auth-form {
  display: grid;
  gap: 12px;
}
.auth-form label {
  display: grid;
  gap: 5px;
  font-size: 13px;
}
.auth-form input {
  padding: 9px 12px;
  border: 1px solid var(--border);
  background: var(--bg);
  border-radius: var(--radius);
  font-size: 14px;
}
.pwd-wrap {
  display: flex;
  gap: 6px;
}
.pwd-wrap input {
  flex: 1;
}
.pwd-eye {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  color: var(--muted);
  border-radius: var(--radius);
  padding: 0 11px;
  font-size: 12px;
}
.pwd-rules {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  font-size: 11.5px;
  margin-top: 2px;
}
.rule-ok { color: #059669; font-weight: 500; }
.rule-pend { color: var(--muted); }
.quick-box {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--border);
}

/* 工作台顶栏与四页签切换栏 */
.space-main { display: grid; gap: 18px; }
.sp-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding-bottom: 16px;
  border-bottom: 1px solid var(--border);
}
.sp-title-row { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.sp-title { margin: 0; font-size: 24px; }
.sp-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }

.sp-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sp-tabs button {
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--muted);
  padding: 8px 14px;
  border-radius: var(--radius);
  font-size: 13px;
  font-weight: 500;
}
.sp-tabs button.active {
  background: var(--accent);
  border-color: var(--accent);
  color: #fff;
}

/* 订阅雷达双栏布局与列表卡片 */
.radar-grid {
  display: grid;
  grid-template-columns: 5fr 7fr;
  gap: 16px;
}
.sp-panel {
  background: var(--surface);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  padding: 18px;
  display: grid;
  gap: 14px;
  align-content: start;
}
.sp-panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border);
  font-size: 14px;
}
.sub-form {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sub-form input, .sub-form select {
  padding: 8px 10px;
  border: 1px solid var(--border);
  background: var(--bg);
  border-radius: var(--radius);
  font-size: 13px;
}
.sub-form input { flex: 1; min-width: 160px; }
.sub-msg {
  padding: 8px 12px;
  border-radius: var(--radius);
  background: var(--accent-bg);
  color: var(--accent-text);
  font-size: 12.5px;
}
.sub-chips {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.sub-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  border-radius: 999px;
  background: var(--surface-alt);
  border: 1px solid var(--border);
  font-size: 13px;
}
.del-btn {
  border: none;
  background: transparent;
  color: var(--muted);
  font-size: 12px;
  padding: 0 2px;
}

/* 订阅列表行（未读提醒左侧强调色条）与笔记预览 */
.item-list { display: grid; gap: 10px; }
.list-row {
  padding: 12px 14px;
  border: 1px solid var(--border);
  background: var(--surface-alt);
  border-radius: var(--radius);
  cursor: pointer;
  display: grid;
  gap: 6px;
}
.list-row.unread { border-left: 4px solid var(--accent); }
.row-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.row-title { font-size: 14.5px; font-weight: 600; }
.note-preview {
  font-size: 13px;
  color: var(--muted);
  white-space: pre-wrap;
  padding-top: 4px;
  border-top: 1px dotted var(--border);
}

/* 响应式断点适配 */
@media (max-width: 900px) {
  .radar-grid { grid-template-columns: 1fr; }
}
</style>
