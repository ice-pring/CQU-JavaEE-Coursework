<script setup>
/**
 * CQU Pulse 文章详情阅读器：提供动态排版（--r-* 变量）、TTS 语音朗读、多图画廊灯箱、Scroll-Spy 目录、
 * 划词摘录、云端笔记与多格式导出。RBAC 约束：“采集透视”HTML 清洗对照面板仅对 ADMIN 角色开放。
 */
import { ref, computed, watch, nextTick, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { apiRequest, authState, fetchSession, readerPrefs, saveReaderPrefs, feedState, markArticleRead } from './api.js'
import AppFooter from './AppFooter.vue'

const route = useRoute()
const router = useRouter()

// 核心阅读状态、画廊灯箱、目录与笔记
const loading = ref(false)
const error = ref('')
const detail = ref(null)
const tab = ref('clean') // 'clean' | 'diff'（diff 仅管理员可见）
const showSettings = ref(false)
const zenMode = ref(false)
const progress = ref(0)
const showBackTop = ref(false)
const toast = ref('')
const galleryImages = ref([])
const lightboxIndex = ref(-1)
const lightboxImage = computed(() => (lightboxIndex.value >= 0 ? galleryImages.value[lightboxIndex.value] || null : null))
const noteText = ref('')
const noteSaving = ref(false)
const related = ref([])
const toc = ref([])
const activeHeadingId = ref('')
const proseRef = ref(null)

// Web Speech API 语音朗读
const speechSupported = typeof window !== 'undefined' && 'speechSynthesis' in window
const speaking = ref(false)
const paused = ref(false)

// 护眼纸色主题与动态排版 CSS 变量
const paperThemes = {
  auto:  { label: '跟随主题', bg: 'var(--bg)', surface: 'var(--surface)', text: 'var(--text)', muted: 'var(--muted)', border: 'var(--border)', alt: 'var(--surface-alt)' },
  warm:  { label: '暖纸护眼', bg: '#F4EFE2',   surface: '#FAF6EC',        text: '#2B241A',     muted: '#736552',      border: '#DFD5C0',       alt: '#EFE7D4' },
  green: { label: '豆沙护眼', bg: '#E3EFE4',   surface: '#EFF6EF',        text: '#1D2D21',     muted: '#536D59',      border: '#C5DBC7',       alt: '#DFECE0' },
  night: { label: '深夜暗黑', bg: '#111318',   surface: '#181B22',        text: '#E6E9F0',     muted: '#949CA9',      border: '#282D38',       alt: '#20242E' },
}

const activePaper = computed(() => paperThemes[readerPrefs.paper] || paperThemes.auto)

const isAdmin = computed(() => authState.authenticated && authState.role === 'ADMIN')

// 管理员退出登录或权限降级时立即切回纯净阅读，防止越权面板残留
watch(isAdmin, (ok) => {
  if (!ok && tab.value === 'diff') tab.value = 'clean'
})

// 基于首页缓存的文章序列计算上下篇导航
const currentId = computed(() => Number(route.params.id))
const prevNext = computed(() => {
  const ids = feedState.lastArticleIds || []
  const idx = ids.indexOf(currentId.value)
  if (idx < 0) return { prev: null, next: null }
  return {
    prev: idx > 0 ? ids[idx - 1] : null,
    next: idx < ids.length - 1 ? ids[idx + 1] : null,
  }
})

// 映射阅读偏好至根节点局部 CSS 变量，实现字号/行距/版宽/纸色无闪烁响应
const articleStyleVars = computed(() => ({
  '--r-bg': activePaper.value.bg,
  '--r-surface': activePaper.value.surface,
  '--r-text': activePaper.value.text,
  '--r-muted': activePaper.value.muted,
  '--r-border': activePaper.value.border,
  '--r-alt': activePaper.value.alt,
  '--r-max-w': `${readerPrefs.width}px`,
  '--r-font-size': `${readerPrefs.fontSize}px`,
  '--r-line-height': String(readerPrefs.lineHeight),
  '--r-font-family': readerPrefs.fontFamily === 'serif'
    ? '"Noto Serif SC", "Source Han Serif SC", "STZhongsong", "Songti SC", Georgia, serif'
    : '"Noto Sans SC", "PingFang SC", "MiSans", "Microsoft YaHei UI", "Microsoft YaHei", system-ui, sans-serif',
}))

// 2.2s 自动消失，仅清空匹配文案避免误清后续新通知
function notify(msg) {
  toast.value = msg
  setTimeout(() => {
    if (toast.value === msg) toast.value = ''
  }, 2200)
}

// 文章加载、目录构建与云端笔记

/** 加载文章详情并串联已读上报、延伸推荐、云端笔记与目录/画廊解析。 */
async function load(id) {
  if (!id) return
  stopSpeech()
  loading.value = true
  error.value = ''
  tab.value = 'clean'
  try {
    detail.value = await apiRequest(`/api/articles/${id}`)
    markArticleRead(detail.value.article.id)
    document.title = `${detail.value.article.title} · CQU Pulse`
    related.value = []
    // 延伸阅读异步拉取，不阻塞正文首屏
    apiRequest(`/api/articles/${id}/related?limit=4`).then((r) => { related.value = r || [] }).catch(() => {})
    if (!authState.loaded) await fetchSession().catch(() => {})
    if (authState.authenticated) {
      apiRequest(`/api/reader/history/${id}`, { method: 'POST' }).catch(() => {})
      apiRequest(`/api/reader/notes/${id}`).then((n) => { noteText.value = n.content || '' }).catch(() => {})
    } else {
      noteText.value = ''
    }
  } catch (e) {
    error.value = e.message || '加载文章详情失败'
  } finally {
    loading.value = false
    if (detail.value && !error.value) {
      await nextTick()
      buildToc()
    }
  }
}

// 从“采集透视”切回“纯净阅读”时正文 DOM 会重建，需重新绑定画廊图片与目录锚点
watch(tab, async (nextTab) => {
  if (nextTab === 'clean' && detail.value) {
    await nextTick()
    buildToc()
  }
})

/** 扫描净化正文 DOM：收集配图供画廊灯箱使用，并为 >= 2 个小标题注入锚点以驱动 Scroll-Spy 目录。 */
function buildToc() {
  toc.value = []
  activeHeadingId.value = ''
  galleryImages.value = []
  lightboxIndex.value = -1
  const root = proseRef.value
  if (!root) return
  galleryImages.value = Array.from(root.querySelectorAll('img'))
    .filter((img) => img.src)
    .map((img) => ({ src: img.src, alt: (img.alt || '').trim() }))
  const headings = root.querySelectorAll('h2, h3, h4')
  if (headings.length < 2) return
  const list = []
  headings.forEach((el, idx) => {
    const text = (el.textContent || '').trim()
    if (text.length >= 2) {
      const anchor = `sec-h-${idx}`
      el.id = anchor
      list.push({ id: anchor, text, level: el.tagName })
    }
  })
  toc.value = list
  activeHeadingId.value = list[0]?.id || ''
}

function jumpToHeading(id) {
  const el = document.getElementById(id)
  if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

async function saveNote() {
  if (!detail.value || !authState.authenticated) return
  noteSaving.value = true
  try {
    await apiRequest(`/api/reader/notes/${detail.value.article.id}`, {
      method: 'PUT',
      body: { content: noteText.value },
    })
    notify(noteText.value.trim() ? '阅读笔记已同步至云端' : '已清空该篇笔记')
  } catch (e) {
    notify(e.message || '保存笔记失败')
  } finally {
    noteSaving.value = false
  }
}

// 路由文章 ID 变化（含上下篇/相关推荐切换）时重新加载并回顶
watch(currentId, (id) => {
  load(id)
  window.scrollTo({ top: 0 })
}, { immediate: true })

// Aa 排版设置与剩余阅读时长估算

function adjustFontSize(delta) {
  const next = Math.min(22, Math.max(14, readerPrefs.fontSize + delta))
  readerPrefs.fontSize = next
  saveReaderPrefs()
}

/** 更新阅读偏好并持久化；朗读中修改语速时即时重启朗读使其生效。 */
function setPref(key, val) {
  readerPrefs[key] = val
  saveReaderPrefs()
  if (key === 'speechRate' && speaking.value) {
    stopSpeech()
    startSpeech()
  }
}

async function toggleBookmark() {
  if (!detail.value) return
  const res = await apiRequest(`/api/articles/${detail.value.article.id}/bookmark`, { method: 'POST' })
  detail.value.bookmarked = res.bookmarked
  notify(res.bookmarked ? '已加入收藏' : '已取消收藏')
}

// 引用复制、Markdown 导出与专版打印

async function copyOriginLink() {
  if (!detail.value) return
  try {
    await navigator.clipboard.writeText(detail.value.article.canonicalUrl)
    notify('已复制校内原文链接')
  } catch {
    notify('复制失败，请手动复制')
  }
}

/** 按 GB/T 7714-2015（[EB/OL]）生成参考文献引文并复制。 */
async function copyGbCitation() {
  if (!detail.value) return
  const a = detail.value.article
  const pub = a.publishedAt ? String(a.publishedAt).slice(0, 10) : ''
  const today = new Date().toISOString().slice(0, 10)
  const cite = `${a.author || a.sourceName}. ${a.title}[EB/OL]. (${pub})[${today}]. ${a.canonicalUrl}.`
  try {
    await navigator.clipboard.writeText(cite)
    notify('已复制 GB/T 7714 规范引用格式')
  } catch {
    notify('复制失败，请手动复制')
  }
}

const remainingLabel = computed(() => {
  const mins = Number(detail.value?.article?.readMinutes || 1)
  if (progress.value >= 96) return '已读完'
  const left = Math.max(1, Math.ceil(mins * (1 - progress.value / 100)))
  return `剩余约 ${left} 分钟`
})

function resetReaderPrefs() {
  readerPrefs.fontSize = 16
  readerPrefs.lineHeight = 1.85
  readerPrefs.width = 780
  readerPrefs.fontFamily = 'sans'
  readerPrefs.paper = 'auto'
  readerPrefs.speechRate = 1.0
  saveReaderPrefs()
  notify('已恢复默认阅读排版')
}

async function copySummaryCard() {
  if (!detail.value) return
  const a = detail.value.article
  const lines = [
    `> **${a.title}**`,
    `> 频道：${a.channel} · 来源：${a.sourceName} · 发布：${formatDate(a.publishedAt)}`,
    `> ${a.summary || ''}`,
    `> 原文：${a.canonicalUrl}`,
  ]
  try {
    await navigator.clipboard.writeText(lines.join('\n'))
    notify('已复制 Markdown 摘要卡片')
  } catch {
    notify('复制失败，请手动复制')
  }
}

/** 组装元信息、日程、正文与附件链接为 .md 文件并触发本地下载。 */
function exportMarkdown() {
  if (!detail.value) return
  const a = detail.value.article
  const lines = [
    `# ${a.title}`,
    '',
    `- **来源**：${a.sourceName}（${a.host}）`,
    `- **频道**：${a.channel}`,
    `- **发布时间**：${formatDate(a.publishedAt)}`,
    `- **原文链接**：${a.canonicalUrl}`,
  ]
  if (a.eventSpeaker) lines.push(`- **主讲人**：${a.eventSpeaker}`)
  if (a.eventTimeText) lines.push(`- **日程时间**：${a.eventTimeText}`)
  if (a.eventLocation) lines.push(`- **日程地点**：${a.eventLocation}`)
  lines.push('', '---', '', a.plainText || a.summary || '')
  if (detail.value.attachments?.length) {
    lines.push('', '## 原文附件', '')
    for (const att of detail.value.attachments) {
      lines.push(`- [${att.fileName}](${att.fileUrl}) (${att.fileExt})`)
    }
  }
  const blob = new Blob([lines.join('\n')], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `CQUPulse-${a.id}.md`
  link.click()
  URL.revokeObjectURL(url)
  notify('已导出 Markdown 笔记')
}

// 打印前收起设置面板，配合 @media print 输出归档版面
function printArticle() {
  showSettings.value = false
  window.print()
}

// Web Speech API 语音朗读控制

/** 启动中文语音朗读（先 cancel 清空队列避免叠音）。 */
function startSpeech() {
  if (!speechSupported || !detail.value) return
  window.speechSynthesis.cancel()
  const a = detail.value.article
  const text = `${a.title}。${a.plainText || a.summary || ''}`
  const utter = new SpeechSynthesisUtterance(text)
  utter.lang = 'zh-CN'
  utter.rate = readerPrefs.speechRate || 1.0
  utter.onend = () => { speaking.value = false; paused.value = false }
  utter.onerror = () => { speaking.value = false; paused.value = false }
  window.speechSynthesis.speak(utter)
  speaking.value = true
  paused.value = false
}

/** TTS 状态机：idle -> speaking -> paused -> speaking。 */
function toggleSpeech() {
  if (!speechSupported) {
    notify('当前浏览器不支持语音合成朗读')
    return
  }
  if (!speaking.value) {
    startSpeech()
  } else if (paused.value) {
    window.speechSynthesis.resume()
    paused.value = false
  } else {
    window.speechSynthesis.pause()
    paused.value = true
  }
}

/** 中止朗读并重置状态（切篇或卸载时必须调用，防止后台继续出声）。 */
function stopSpeech() {
  if (speechSupported) {
    window.speechSynthesis.cancel()
  }
  speaking.value = false
  paused.value = false
}

// 划词摘录浮窗工具条
const selBar = ref({ visible: false, text: '', top: 0, left: 0 })

/** 检测正文 4~400 字有效选区，计算包围盒坐标并弹出划词工具条。 */
function onProseMouseup() {
  const sel = window.getSelection?.()
  const raw = (sel?.toString() || '').replace(/\s+/g, ' ').trim()
  if (raw.length < 4 || raw.length > 400 || !sel.rangeCount) {
    selBar.value.visible = false
    return
  }
  const rect = sel.getRangeAt(0).getBoundingClientRect()
  if (!rect || (rect.width === 0 && rect.height === 0)) {
    selBar.value.visible = false
    return
  }
  // 将悬浮工具条坐标钳制在视口安全边距内，避免贴边溢出或被吸顶栏遮挡
  const left = Math.max(120, Math.min(window.innerWidth - 120, rect.left + rect.width / 2))
  const top = Math.max(64, rect.top - 48)
  selBar.value = { visible: true, text: raw, top, left }
}

/** 将划词选段以 Markdown 引用追加到云端笔记并滚动定位至笔记区。 */
async function quoteSelectionToNote() {
  const txt = selBar.value.text
  selBar.value.visible = false
  window.getSelection?.()?.removeAllRanges()
  if (!txt) return
  if (!authState.authenticated) {
    notify('请先登录个人空间以保存云端划词摘录')
    return
  }
  const quote = `> 「${txt}」`
  noteText.value = noteText.value.trim() ? `${noteText.value.trim()}\n\n${quote}` : quote
  await saveNote()
  document.querySelector('.r-note-card')?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

async function copySelectionWithSource() {
  const txt = selBar.value.text
  selBar.value.visible = false
  window.getSelection?.()?.removeAllRanges()
  if (!txt || !detail.value) return
  const a = detail.value.article
  try {
    await navigator.clipboard.writeText(`「${txt}」——《${a.title}》(${a.canonicalUrl})`)
    notify('已复制附带出处的选段引文')
  } catch {
    notify('复制失败，请手动复制')
  }
}

// 多图画廊灯箱控制

/** 正文区事件委托：点击配图打开对应下标的高清灯箱。 */
function onProseClick(ev) {
  if (ev.target && ev.target.tagName === 'IMG' && ev.target.src) {
    if (!galleryImages.value.length && proseRef.value) {
      galleryImages.value = Array.from(proseRef.value.querySelectorAll('img'))
        .filter((img) => img.src)
        .map((img) => ({ src: img.src, alt: (img.alt || '').trim() }))
    }
    let idx = galleryImages.value.findIndex((item) => item.src === ev.target.src)
    if (idx < 0) {
      galleryImages.value = [{ src: ev.target.src, alt: (ev.target.alt || '').trim() }]
      idx = 0
    }
    lightboxIndex.value = idx
  }
}

// 取模实现画廊首尾循环切图
function stepLightbox(delta) {
  const len = galleryImages.value.length
  if (len <= 1) return
  lightboxIndex.value = (lightboxIndex.value + delta + len) % len
}

function closeLightbox() {
  lightboxIndex.value = -1
}

// 滚动进度监听与 Scroll-Spy 目录追踪

/** 被动滚动监听：更新阅读进度与回顶浮标，并按视口 <= 130px 阈值高亮当前目录节（Scroll-Spy）。 */
function onScroll() {
  const doc = document.documentElement
  const scrollable = doc.scrollHeight - window.innerHeight
  progress.value = scrollable <= 0 ? 100 : Math.min(100, Math.max(0, Math.round((window.scrollY / scrollable) * 100)))
  showBackTop.value = window.scrollY > 360
  if (toc.value.length) {
    let cur = toc.value[0].id
    for (const h of toc.value) {
      const el = document.getElementById(h.id)
      if (el && el.getBoundingClientRect().top <= 130) {
        cur = h.id
      }
    }
    activeHeadingId.value = cur
  }
}

// 阅读器全键盘快捷键系统

/**
 * 键盘分发：Esc 按 划词浮窗 -> 灯箱 -> Aa 设置 -> 专注模式 栈序逐层关闭；
 * 灯箱态 ←/→ 切图，常规阅读态支持切篇、专注（F）、收藏（B）与字号调节（[ / ]）。
 */
function onKeydown(ev) {
  const tag = ev.target?.tagName
  const typing = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT'
  if (ev.key === 'Escape') {
    if (selBar.value.visible) selBar.value.visible = false
    else if (lightboxIndex.value >= 0) closeLightbox()
    else if (showSettings.value) showSettings.value = false
    else if (zenMode.value) zenMode.value = false
  } else if (lightboxIndex.value >= 0) {
    if (ev.key === 'ArrowLeft') {
      ev.preventDefault()
      stepLightbox(-1)
    } else if (ev.key === 'ArrowRight') {
      ev.preventDefault()
      stepLightbox(1)
    }
  } else if (!typing) {
    if (ev.key === 'ArrowLeft' && prevNext.value.prev) {
      router.push(`/articles/${prevNext.value.prev}`)
    } else if (ev.key === 'ArrowRight' && prevNext.value.next) {
      router.push(`/articles/${prevNext.value.next}`)
    } else if (ev.key === 'f' || ev.key === 'F') {
      zenMode.value = !zenMode.value
    } else if ((ev.key === 'b' || ev.key === 'B') && detail.value) {
      toggleBookmark()
    } else if (ev.key === '[') {
      adjustFontSize(-2)
      notify(`正文字号：${readerPrefs.fontSize}px`)
    } else if (ev.key === ']') {
      adjustFontSize(2)
      notify(`正文字号：${readerPrefs.fontSize}px`)
    }
  }
}

function scrollTop() {
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

function formatDate(dt) {
  if (!dt) return ''
  return String(dt).replace('T', ' ').slice(0, 16)
}

// 点击外部空白处收起 Aa 设置面板与划词浮窗
function onReaderDocClick(ev) {
  if (showSettings.value && !ev.target?.closest?.('.aa-popover') && !ev.target?.closest?.('.aa-toggle-btn')) {
    showSettings.value = false
  }
  if (selBar.value.visible && !ev.target?.closest?.('.sel-popover') && !ev.target?.closest?.('.r-prose')) {
    selBar.value.visible = false
  }
}

onMounted(() => {
  window.addEventListener('scroll', onScroll, { passive: true })
  window.addEventListener('keydown', onKeydown)
  document.addEventListener('click', onReaderDocClick)
})

onUnmounted(() => {
  stopSpeech()
  window.removeEventListener('scroll', onScroll)
  window.removeEventListener('keydown', onKeydown)
  document.removeEventListener('click', onReaderDocClick)
})
</script>

<template>
  <!-- 根节点注入动态排版与护眼纸色 CSS 变量（--r-*） -->
  <div class="reader-root" :style="articleStyleVars">
    <!-- 顶部实时阅读进度条（打印时自动隐藏） -->
    <div class="progress-track no-print">
      <div class="progress-fill" :style="{ width: progress + '%' }"></div>
    </div>

    <!-- 吸顶沉浸阅读工具栏：返回目录、RBAC 视图切换、听新闻、Aa 排版、收藏、专注模式、导出与打印 -->
    <header v-if="!zenMode" class="reader-topbar no-print">
      <div class="topbar-inner">
        <div class="tb-left">
          <button class="r-btn" @click="router.push('/')">← 返回新闻列表</button>
          <!-- 管理员专属 RBAC 切换器：纯净阅读 vs 采集透视（HTML 清洗对照） -->
          <div v-if="isAdmin" class="tb-tabs">
            <button :class="{ active: tab === 'clean' }" @click="tab = 'clean'">纯净阅读</button>
            <button :class="{ active: tab === 'diff' }" @click="tab = 'diff'">采集透视 (管理员)</button>
          </div>
        </div>

        <div class="tb-right">
          <span v-if="detail" class="mono r-rem-pill">{{ remainingLabel }}</span>
          <button v-if="speechSupported && detail" class="r-btn" :class="{ 'r-btn-accent': speaking }" @click="toggleSpeech">
            {{ !speaking ? '🔊 听新闻' : (paused ? '▶ 继续朗读' : '⏸ 暂停朗读') }}
          </button>
          <button v-if="speaking" class="r-btn" @click="stopSpeech">⏹ 停止</button>

          <button class="r-btn aa-toggle-btn" :class="{ 'r-btn-accent': showSettings }" @click="showSettings = !showSettings">
            Aa 阅读设置
          </button>
          <button v-if="detail" class="r-btn" @click="toggleBookmark">
            {{ detail.bookmarked ? '★ 已收藏' : '☆ 收藏' }}
          </button>
          <button class="r-btn" @click="zenMode = true" title="进入无干扰沉浸模式">⛶ 专注</button>
          <button v-if="detail" class="r-btn" @click="exportMarkdown" title="导出 Markdown 笔记">⬇ MD</button>
          <button v-if="detail" class="r-btn" @click="printArticle" title="打印或另存为 PDF">🖨 打印</button>
        </div>
      </div>

      <!-- Aa 排版、护眼纸色与语音语速浮动设置抽屉 -->
      <div v-if="showSettings" class="aa-popover">
        <div class="aa-row">
          <span class="aa-label">字号</span>
          <div class="aa-controls">
            <button class="r-btn" :disabled="readerPrefs.fontSize <= 14" @click="adjustFontSize(-2)">A-</button>
            <span class="mono aa-val">{{ readerPrefs.fontSize }}px</span>
            <button class="r-btn" :disabled="readerPrefs.fontSize >= 22" @click="adjustFontSize(2)">A+</button>
          </div>
        </div>

        <div class="aa-row">
          <span class="aa-label">字体</span>
          <div class="aa-seg">
            <button :class="{ active: readerPrefs.fontFamily === 'sans' }" @click="setPref('fontFamily', 'sans')">无衬线黑体</button>
            <button :class="{ active: readerPrefs.fontFamily === 'serif' }" @click="setPref('fontFamily', 'serif')">报刊宋体</button>
          </div>
        </div>

        <div class="aa-row">
          <span class="aa-label">行距</span>
          <div class="aa-seg">
            <button :class="{ active: readerPrefs.lineHeight === 1.65 }" @click="setPref('lineHeight', 1.65)">紧凑</button>
            <button :class="{ active: readerPrefs.lineHeight === 1.85 }" @click="setPref('lineHeight', 1.85)">舒适</button>
            <button :class="{ active: readerPrefs.lineHeight === 2.15 }" @click="setPref('lineHeight', 2.15)">宽松</button>
          </div>
        </div>

        <div class="aa-row">
          <span class="aa-label">版宽</span>
          <div class="aa-seg">
            <button :class="{ active: readerPrefs.width === 680 }" @click="setPref('width', 680)">窄版</button>
            <button :class="{ active: readerPrefs.width === 780 }" @click="setPref('width', 780)">标准</button>
            <button :class="{ active: readerPrefs.width === 980 }" @click="setPref('width', 980)">宽幅</button>
          </div>
        </div>

        <div class="aa-row">
          <span class="aa-label">纸色</span>
          <div class="aa-papers">
            <button
              v-for="(pt, key) in paperThemes"
              :key="key"
              :class="{ active: readerPrefs.paper === key }"
              @click="setPref('paper', key)"
            >
              {{ pt.label }}
            </button>
          </div>
        </div>

        <div class="aa-row" v-if="speechSupported">
          <span class="aa-label">语速</span>
          <div class="aa-seg">
            <button v-for="rate in [0.8, 1.0, 1.25, 1.5]" :key="rate" :class="{ active: readerPrefs.speechRate === rate }" @click="setPref('speechRate', rate)">
              {{ rate }}x
            </button>
          </div>
        </div>

        <div class="aa-row">
          <button class="r-btn" @click="resetReaderPrefs">↺ 恢复默认</button>
        </div>
      </div>
    </header>

    <!-- 专注模式悬浮退出胶囊 -->
    <button v-else class="zen-exit no-print" @click="zenMode = false">✕ 退出专注模式 (Esc)</button>

    <!-- 居中主阅读纸面容器 -->
    <main class="reader-container">
      <div v-if="loading" class="state-msg">正在加载文章...</div>
      <div v-else-if="error" class="state-msg status-err">{{ error }}</div>

      <article v-else-if="detail" class="reader-sheet">
        <!-- 打印专版报眉（屏幕态隐藏，仅 @media print 导出 PDF/纸质剪报时展示） -->
        <div class="print-only print-masthead">
          <strong>CQU Pulse · 重大脉动</strong>
          <span class="mono">重庆大学校内新闻归档打印版 · {{ detail.article.canonicalUrl }}</span>
        </div>

        <!-- 视图标签 1：沉浸式纯净阅读 -->
        <template v-if="tab === 'clean'">
          <!-- 文章元信息条与多图画廊快捷入口 -->
          <div class="meta-bar">
            <span class="pill">{{ detail.article.channel }}</span>
            <span class="pill pill-muted">{{ detail.article.sourceName }}</span>
            <button
              v-if="galleryImages.length"
              class="pill pill-gallery no-print"
              @click="lightboxIndex = 0"
              title="打开多图画廊灯箱浏览"
            >
              📷 {{ galleryImages.length }} 张配图 · 画廊
            </button>
            <span class="mono meta-info">
              发布于 {{ formatDate(detail.article.publishedAt) }} · 约 {{ detail.article.plainText?.length || 0 }} 字 · 阅读约 {{ detail.article.readMinutes }} 分钟
            </span>
          </div>

          <h1 class="r-title">{{ detail.article.title }}</h1>

          <!-- 署名与文献引用/原文直达操作栏 -->
          <div class="byline">
            <span>作者 / 供稿：{{ detail.article.author }}</span>
            <div class="byline-actions no-print">
              <button class="link-btn" @click="copySummaryCard">复制摘要卡片</button>
              <button class="link-btn" @click="copyGbCitation" title="按 GB/T 7714-2015 复制参考文献条目">复制 GB/T 7714 引用</button>
              <button class="link-btn" @click="copyOriginLink">复制原文链接</button>
              <a :href="detail.article.canonicalUrl" target="_blank" rel="noopener" class="link-btn">访问校内原网页 ↗</a>
            </div>
          </div>

          <!-- 自动抽取的校园日程/讲座卡片 + 一键导出 .ics 日历文件 -->
          <section v-if="detail.hasCalendarEvent" class="r-event-card">
            <div class="r-event-head">
              <strong>校园日程与讲座信息</strong>
              <a class="btn btn-primary no-print" :href="`/api/articles/${detail.article.id}/ics`">
                📅 导出 .ics 日历
              </a>
            </div>
            <div class="r-event-grid">
              <div v-if="detail.article.eventSpeaker"><span>主讲人：</span>{{ detail.article.eventSpeaker }}</div>
              <div v-if="detail.article.eventTimeText"><span>时间：</span>{{ detail.article.eventTimeText }}</div>
              <div v-if="detail.article.eventLocation"><span>地点：</span>{{ detail.article.eventLocation }}</div>
            </div>
          </section>

          <!-- 跨站多源去重归并后的同步报道链接芯片 -->
          <section v-if="detail.aliases && detail.aliases.length" class="r-alias-card">
            <span class="r-alias-label">同步报道来源（{{ detail.aliases.length + 1 }}）：</span>
            <a :href="detail.article.canonicalUrl" target="_blank" rel="noopener" class="r-src-chip">
              {{ detail.article.sourceName }} ↗
            </a>
            <a v-for="al in detail.aliases" :key="al.id" :href="al.originUrl" target="_blank" rel="noopener" class="r-src-chip">
              {{ al.sourceName }} ↗
            </a>
          </section>

          <!-- Scroll-Spy 自动正文目录（正文包含 >= 2 个小标题时自动生成） -->
          <nav v-if="toc.length" class="r-toc no-print" aria-label="正文目录">
            <div class="r-toc-title">本文目录</div>
            <div class="r-toc-links">
              <button v-for="h in toc" :key="h.id" :class="{ active: activeHeadingId === h.id }" @click="jumpToHeading(h.id)">{{ h.text }}</button>
            </div>
          </nav>

          <!-- 经 Jsoup 白名单净化的正文区（点击配图弹出画廊灯箱，划词触发摘录浮窗） -->
          <div ref="proseRef" class="r-prose" @click="onProseClick" @mouseup="onProseMouseup" v-html="detail.article.cleanHtml || `<p>${detail.article.summary}</p>`"></div>

          <!-- 自动抽取的原文文档附件直链列表 -->
          <section v-if="detail.attachments && detail.attachments.length" class="r-attach-card">
            <div class="r-attach-head">原文附件（{{ detail.attachments.length }} 份）</div>
            <div class="r-attach-list">
              <a v-for="att in detail.attachments" :key="att.id" :href="att.fileUrl" target="_blank" rel="noopener" class="r-attach-item">
                <span>📎 {{ att.fileName }}</span>
                <span class="pill pill-secondary mono">{{ att.fileExt }} · 直链下载</span>
              </a>
            </div>
          </section>

          <!-- 个人云端阅读笔记区（登录用户可同步编辑保存，访客展示登录引导） -->
          <section class="r-note-card no-print">
            <div class="r-note-head">
              <strong>📝 个人阅读笔记</strong>
              <button v-if="authState.authenticated" class="btn btn-primary" :disabled="noteSaving" @click="saveNote">
                {{ noteSaving ? '保存中...' : '保存云端笔记' }}
              </button>
              <button v-else class="btn" @click="router.push('/me')">登录解锁云端笔记与订阅</button>
            </div>
            <textarea
              v-if="authState.authenticated"
              v-model="noteText"
              rows="3"
              class="r-note-input"
              placeholder="记录这篇校内新闻或学术讲座的重点摘录、问题思考..."
            ></textarea>
            <div v-else class="r-note-hint">当前为免登录访客阅读模式；登录后可在此保存云端笔记、跨设备同步收藏并开启关键词订阅提醒。</div>
          </section>

          <!-- 相关延伸阅读推荐（基于共享关键词匹配） -->
          <section v-if="related.length" class="r-related no-print">
            <div class="r-related-head">
              <strong>相关延伸阅读</strong>
            </div>
            <div class="r-related-grid">
              <article v-for="rel in related" :key="rel.id" class="r-rel-card" @click="router.push(`/articles/${rel.id}`)">
                <div class="r-rel-meta">
                  <span class="pill">{{ rel.channel }}</span>
                  <span class="mono" style="font-size:11.5px;color:var(--r-muted)">{{ rel.publishedAt }}</span>
                </div>
                <div class="r-rel-title">{{ rel.title }}</div>
                <div v-if="rel.sharedKeywords?.length" class="r-rel-tags">
                  <span v-for="kw in rel.sharedKeywords" :key="kw" class="r-kw">#{{ kw }}</span>
                </div>
              </article>
            </div>
          </section>

          <!-- 文末上一篇/下一篇连读导航与键盘快捷键提示 -->
          <nav class="r-footer-nav no-print">
            <button v-if="prevNext.prev" class="r-btn" @click="router.push(`/articles/${prevNext.prev}`)">← 上一篇</button>
            <span class="mono" style="font-size:11.5px;color:var(--r-muted)">快捷键：← / → 切篇 · F 专注 · B 收藏 · [ / ] 字号 · Esc 退出</span>
            <div style="display:flex;gap:8px">
              <button class="r-btn" @click="router.push('/')">返回新闻目录</button>
              <button v-if="prevNext.next" class="r-btn" @click="router.push(`/articles/${prevNext.next}`)">下一篇 →</button>
            </div>
          </nav>
        </template>

        <!-- 视图标签 2：管理员专属采集透视（HTML 清洗对照） -->
        <template v-else>
          <h2 class="r-title" style="font-size:22px">采集透视：原始 HTML vs 清洗净化结果</h2>
          <p class="diff-desc">
            直观验证 5 步责任链（<code>XssSanitizeProcessor</code> → <code>UrlNormalizeProcessor</code> →
            <code>ImageCacheProcessor</code> → <code>MetadataExtractProcessor</code> → <code>FingerprintProcessor</code>）对真实校内网页的清洗效果。
          </p>

          <div class="diff-block">
            <div class="diff-hd status-warn">1. 源站原始 HTML 样本</div>
            <pre class="mono diff-pre">{{ detail.article.rawHtmlSample }}</pre>
          </div>
          <div class="diff-block diff-clean">
            <div class="diff-hd status-ok">2. Jsoup Safelist 白名单净化后的安全 HTML（图片已本地防盗链缓存）</div>
            <pre class="mono diff-pre">{{ detail.article.cleanHtml }}</pre>
          </div>
          <div class="diff-block">
            <div class="diff-hd">3. 抽取的结构化元数据与去重指纹</div>
            <pre class="mono diff-pre">{{ JSON.stringify({
              id: detail.article.id,
              canonicalUrl: detail.article.canonicalUrl,
              sourceCode: detail.article.sourceCode,
              contentSha256: detail.article.contentSha256,
              simhash64: String(detail.article.simhash64),
              event: {
                speaker: detail.article.eventSpeaker,
                time: detail.article.eventTimeText,
                location: detail.article.eventLocation,
              },
              attachments: detail.attachments.length,
              mergedAliases: detail.aliases.length,
            }, null, 2) }}</pre>
          </div>
        </template>
      </article>
    </main>

    <!-- 划词摘录悬浮工具条（使用 @mousedown.prevent 防止点击瞬间清除文本选区） -->
    <div v-if="selBar.visible" class="sel-popover no-print" :style="{ top: selBar.top + 'px', left: selBar.left + 'px' }">
      <button @mousedown.prevent="quoteSelectionToNote">📝 摘录到笔记</button>
      <span class="sel-sep"></span>
      <button @mousedown.prevent="copySelectionWithSource">📋 复制引文</button>
    </div>

    <!-- 右下角阅读进度与返回顶部浮标 -->
    <button v-if="showBackTop" class="back-top no-print mono" @click="scrollTop" title="回到顶部">
      ↑ {{ progress }}%
    </button>

    <!-- 底部轻量状态反馈 Toast -->
    <div v-if="toast" class="r-toast no-print">{{ toast }}</div>

    <!-- 多图高清画廊灯箱（支持 ← / → 循环切图与 Esc / 点击蒙层关闭） -->
    <div v-if="lightboxImage" class="lightbox no-print" @click="closeLightbox">
      <div class="lb-stage" @click.stop>
        <button v-if="galleryImages.length > 1" class="lb-nav lb-prev" @click="stepLightbox(-1)" aria-label="上一张">‹</button>
        <img :src="lightboxImage.src" :alt="lightboxImage.alt || '高清预览'" />
        <button v-if="galleryImages.length > 1" class="lb-nav lb-next" @click="stepLightbox(1)" aria-label="下一张">›</button>
      </div>
      <div class="lb-bar mono" @click.stop>
        <span v-if="galleryImages.length > 1" class="lb-counter">{{ lightboxIndex + 1 }} / {{ galleryImages.length }}</span>
        <span v-if="lightboxImage.alt" class="lb-cap">{{ lightboxImage.alt }}</span>
        <span class="lightbox-tip">{{ galleryImages.length > 1 ? '← / → 切换大图 · ' : '' }}点击空白处或按 Esc 关闭</span>
        <button class="lb-close" @click="closeLightbox">✕ 关闭</button>
      </div>
    </div>

    <AppFooter v-if="!zenMode" class="no-print" />
  </div>
</template>

<style scoped>
/* 阅读器根容器与顶部进度条 */
.reader-root {
  min-height: 100vh;
  background: var(--r-bg);
  color: var(--r-text);
  transition: background-color 0.2s ease, color 0.2s ease;
}

.progress-track {
  position: fixed;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  z-index: 60;
  background: transparent;
}
.progress-fill {
  height: 100%;
  background: var(--accent);
  transition: width 0.12s linear;
}

/* 吸顶阅读工具栏、RBAC 标签页与按钮 */
.reader-topbar {
  position: sticky;
  top: 0;
  z-index: 40;
  background: var(--r-surface);
  border-bottom: 1px solid var(--r-border);
  backdrop-filter: blur(8px);
}
.topbar-inner {
  max-width: 1180px;
  margin: 0 auto;
  padding: 10px 20px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.tb-left, .tb-right {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.tb-tabs {
  display: inline-flex;
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: 8px;
  padding: 2px;
}
.tb-tabs button {
  border: none;
  background: transparent;
  color: var(--r-muted);
  padding: 5px 11px;
  font-size: 12px;
  font-weight: 500;
  border-radius: 6px;
}
.tb-tabs button.active {
  background: var(--accent);
  color: #fff;
}

.r-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 1px solid var(--r-border);
  background: var(--r-surface);
  color: var(--r-text);
  padding: 6px 12px;
  border-radius: 8px;
  font-size: 12.5px;
  font-weight: 500;
}
.r-btn:hover:not(:disabled) { opacity: 0.88; }
.r-rem-pill {
  font-size: 11.5px;
  color: var(--r-muted);
  padding: 4px 9px;
  border-radius: 999px;
  background: var(--r-alt);
  white-space: nowrap;
}
.r-btn:disabled { opacity: 0.45; cursor: not-allowed; }
.r-btn-accent {
  background: var(--accent);
  border-color: var(--accent);
  color: #fff;
}

/* Aa 排版、护眼纸色与语速浮动设置面板 */
.aa-popover {
  max-width: 1180px;
  margin: 0 auto;
  padding: 14px 20px 16px;
  border-top: 1px solid var(--r-border);
  background: var(--r-surface);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 16px 24px;
}
.aa-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.aa-label {
  font-size: 12px;
  color: var(--r-muted);
  font-weight: 600;
}
.aa-controls {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}
.aa-val {
  font-size: 12px;
  min-width: 38px;
  text-align: center;
}
.aa-seg, .aa-papers {
  display: inline-flex;
  gap: 4px;
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: 8px;
  padding: 2px;
}
.aa-seg button, .aa-papers button {
  border: none;
  background: transparent;
  color: var(--r-muted);
  font-size: 12px;
  padding: 4px 9px;
  border-radius: 6px;
}
.aa-seg button.active, .aa-papers button.active {
  background: var(--accent);
  color: #fff;
  font-weight: 600;
}

/* 专注模式浮钮与主阅读纸面布局 */
.zen-exit {
  position: fixed;
  top: 16px;
  right: 20px;
  z-index: 50;
  border: 1px solid var(--r-border);
  background: var(--r-surface);
  color: var(--r-text);
  padding: 7px 14px;
  border-radius: 999px;
  font-size: 12px;
  box-shadow: 0 4px 16px rgba(0, 0, 0, 0.14);
}

.reader-container {
  max-width: var(--r-max-w);
  margin: 0 auto;
  padding: 28px 20px 72px;
  transition: max-width 0.2s ease;
}

.reader-sheet {
  background: var(--r-surface);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
  padding: 36px 44px 42px;
  box-shadow: 0 4px 24px rgba(0, 0, 0, 0.04);
}

.state-msg {
  padding: 80px 20px;
  text-align: center;
  color: var(--r-muted);
}

/* 元信息栏、标题、署名与结构化卡片（日程 / 多源归并） */
.meta-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}
.meta-info {
  font-size: 12px;
  color: var(--r-muted);
}
.pill-gallery {
  border: 1px solid var(--accent);
  background: var(--r-alt);
  color: var(--accent);
  font-weight: 600;
  cursor: pointer;
}
.pill-gallery:hover {
  background: var(--accent);
  color: #fff;
}

.r-title {
  font-family: var(--r-font-family);
  font-size: clamp(22px, 3vw, 30px);
  line-height: 1.38;
  margin: 0 0 14px;
  font-weight: 700;
}

.byline {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 16px;
  margin-bottom: 22px;
  border-bottom: 1px solid var(--r-border);
  font-size: 13px;
  color: var(--r-muted);
}
.byline-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 14px;
}
.link-btn {
  border: none;
  background: transparent;
  padding: 0;
  color: var(--accent);
  font-size: 13px;
  font-weight: 500;
  white-space: nowrap;
}
.link-btn:hover { text-decoration: underline; }

.r-event-card {
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-left: 4px solid var(--accent);
  border-radius: var(--radius);
  padding: 16px 18px;
  margin-bottom: 22px;
}
.r-event-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 14px;
  margin-bottom: 10px;
}
.r-event-grid {
  display: grid;
  gap: 6px;
  font-size: 13.5px;
}
.r-event-grid span { color: var(--r-muted); }

.r-alias-card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
  padding: 10px 14px;
  margin-bottom: 22px;
  font-size: 12.5px;
}
.r-alias-label {
  color: var(--r-muted);
  font-weight: 500;
}
.r-src-chip {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--r-surface);
  border: 1px solid var(--r-border);
  color: var(--accent);
  font-weight: 500;
  transition: border-color 0.14s ease, background-color 0.14s ease;
}
.r-src-chip:hover {
  border-color: var(--accent);
  background: var(--accent-bg);
}

/* 动态排版正文区（v-html 穿透样式 :deep） */
.r-prose {
  font-family: var(--r-font-family);
  font-size: var(--r-font-size);
  line-height: var(--r-line-height);
  color: var(--r-text);
  word-break: break-word;
}
.r-prose :deep(p) {
  margin: 0 0 1.05em;
  text-align: justify;
}
.r-prose :deep(img) {
  max-width: 100%;
  height: auto;
  display: block;
  margin: 18px auto;
  border-radius: var(--radius);
  border: 1px solid var(--r-border);
  cursor: zoom-in;
}
.r-prose :deep(a) {
  color: var(--accent);
  text-decoration: underline;
}
.r-prose :deep(h2), .r-prose :deep(h3), .r-prose :deep(h4) {
  margin: 1.4em 0 0.6em;
  line-height: 1.4;
}
.r-prose :deep(blockquote) {
  margin: 16px 0;
  padding: 10px 16px;
  border-left: 3px solid var(--accent);
  background: var(--r-alt);
  border-radius: 0 var(--radius) var(--radius) 0;
  color: var(--r-muted);
}
.r-prose :deep(table) {
  width: 100%;
  border-collapse: collapse;
  margin: 18px 0;
  font-size: 0.9em;
  display: block;
  overflow-x: auto;
}
.r-prose :deep(th), .r-prose :deep(td) {
  border: 1px solid var(--r-border);
  padding: 8px 12px;
  text-align: left;
  vertical-align: top;
}
.r-prose :deep(th) {
  background: var(--r-alt);
  font-weight: 600;
}

/* 附件列表、云端笔记、Scroll-Spy 目录与延伸阅读 */
.r-attach-card {
  margin-top: 28px;
  padding: 16px 18px;
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
}
.r-attach-head {
  font-size: 13.5px;
  font-weight: 600;
  margin-bottom: 10px;
}
.r-attach-list { display: grid; gap: 8px; }
.r-attach-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 9px 12px;
  background: var(--r-surface);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
  font-size: 13px;
}

.r-footer-nav {
  margin-top: 34px;
  padding-top: 20px;
  border-top: 1px solid var(--r-border);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}

.r-note-card {
  margin-top: 26px;
  padding: 16px 18px;
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
  display: grid;
  gap: 10px;
}
.r-note-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 13.5px;
}
.r-note-input {
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--r-border);
  background: var(--r-surface);
  color: var(--r-text);
  border-radius: var(--radius);
  font-size: 13.5px;
  line-height: 1.6;
  resize: vertical;
}
.r-note-hint {
  font-size: 12.5px;
  color: var(--r-muted);
}

.r-toc {
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
  padding: 12px 16px;
  margin-bottom: 20px;
}
.r-toc-title {
  font-size: 12px;
  font-weight: 700;
  color: var(--r-muted);
  margin-bottom: 8px;
}
.r-toc-links {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
}
.r-toc-links button {
  border: none;
  background: transparent;
  padding: 2px 6px;
  border-radius: 6px;
  color: var(--accent);
  font-size: 13px;
  text-align: left;
}
.r-toc-links button:hover { text-decoration: underline; }
.r-toc-links button.active {
  background: var(--accent-bg);
  color: var(--accent-text);
  font-weight: 600;
}

.r-related {
  margin-top: 28px;
  display: grid;
  gap: 12px;
}
.r-related-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 14px;
}
.r-related-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.r-rel-card {
  background: var(--r-alt);
  border: 1px solid var(--r-border);
  border-radius: var(--radius);
  padding: 12px 14px;
  cursor: pointer;
  display: grid;
  gap: 6px;
  transition: border-color 0.15s ease;
}
.r-rel-card:hover { border-color: var(--accent); }
.r-rel-meta { display: flex; justify-content: space-between; align-items: center; gap: 6px; }
.r-rel-title { font-size: 13.5px; font-weight: 600; line-height: 1.45; }
.r-rel-tags { display: flex; flex-wrap: wrap; gap: 6px; }
.r-kw { font-size: 11.5px; color: var(--accent); }
@media (max-width: 640px) {
  .r-related-grid { grid-template-columns: 1fr; }
}

/* 管理员采集透视（HTML 清洗对照块） */
.diff-desc {
  font-size: 13px;
  color: var(--r-muted);
  margin: 0 0 16px;
}
.diff-block {
  border: 1px solid var(--r-border);
  background: var(--r-alt);
  border-radius: var(--radius);
  padding: 14px;
  margin-bottom: 16px;
}
.diff-clean { border-color: var(--accent); }
.diff-hd { font-size: 12.5px; font-weight: 600; margin-bottom: 8px; }
.diff-pre {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 280px;
  overflow: auto;
}

/* 悬浮微件（返回顶部、Toast、划词浮窗与多图画廊灯箱） */
.back-top {
  position: fixed;
  right: 22px;
  bottom: 24px;
  z-index: 45;
  border: 1px solid var(--r-border);
  background: var(--r-surface);
  color: var(--r-text);
  padding: 8px 13px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.14);
}

.r-toast {
  position: fixed;
  left: 50%;
  bottom: 28px;
  transform: translateX(-50%);
  z-index: 70;
  background: #111827;
  color: #fff;
  padding: 8px 18px;
  border-radius: 999px;
  font-size: 13px;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.25);
}
.sel-popover {
  position: fixed;
  transform: translateX(-50%);
  z-index: 75;
  background: #111827;
  color: #f9fafb;
  border-radius: 999px;
  padding: 4px 8px;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.3);
}
.sel-popover button {
  border: none;
  background: transparent;
  color: #f9fafb;
  font-size: 12px;
  font-weight: 500;
  padding: 4px 8px;
  border-radius: 999px;
  white-space: nowrap;
}
.sel-popover button:hover {
  background: rgba(255, 255, 255, 0.14);
}
.sel-sep {
  width: 1px;
  height: 14px;
  background: rgba(255, 255, 255, 0.22);
}

.lightbox {
  position: fixed;
  inset: 0;
  z-index: 80;
  background: rgba(8, 12, 20, 0.9);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  padding: 20px;
  cursor: zoom-out;
}
.lb-stage {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 16px;
  max-width: 94vw;
  cursor: default;
}
.lightbox img {
  max-width: 82vw;
  max-height: 80vh;
  border-radius: 8px;
  box-shadow: 0 12px 40px rgba(0, 0, 0, 0.55);
  object-fit: contain;
}
.lb-nav {
  width: 44px;
  height: 44px;
  border-radius: 999px;
  border: 1px solid rgba(255, 255, 255, 0.25);
  background: rgba(15, 23, 42, 0.72);
  color: #fff;
  font-size: 26px;
  line-height: 1;
  display: grid;
  place-items: center;
  flex-shrink: 0;
}
.lb-nav:hover { background: var(--accent); border-color: var(--accent); }
.lb-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding: 6px 14px;
  border-radius: 999px;
  background: rgba(15, 23, 42, 0.8);
  border: 1px solid rgba(255, 255, 255, 0.16);
  color: #e2e8f0;
  font-size: 12px;
  cursor: default;
}
.lb-counter {
  font-weight: 700;
  color: #fff;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--accent);
}
.lb-cap {
  max-width: 360px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.lb-close {
  border: none;
  background: transparent;
  color: #cbd5e1;
  font-size: 12px;
  padding: 2px 6px;
}
.lb-close:hover { color: #fff; }
.lightbox-tip {
  color: #cbd5e1;
  font-size: 12px;
}

/* 移动端适配与 PDF 归档专版打印样式 */
@media (max-width: 768px) {
  .reader-container { padding: 14px 10px 56px; }
  .reader-sheet { padding: 20px 18px 28px; }
}

.print-only {
  display: none;
}

/* 打印/导出 PDF 时隐藏全部交互控件，强制黑白高对比排版并显示剪报归档报眉 */
@media print {
  .no-print { display: none !important; }
  .print-only { display: flex !important; }
  .print-masthead {
    justify-content: space-between;
    align-items: baseline;
    gap: 12px;
    padding-bottom: 10px;
    margin-bottom: 16px;
    border-bottom: 2px solid #000;
    font-size: 11px;
  }
  .reader-root { background: #fff !important; color: #000 !important; }
  .reader-container { max-width: 100% !important; padding: 0 !important; }
  .reader-sheet { border: none !important; box-shadow: none !important; padding: 0 !important; }
}
</style>
