<script setup>
/**
 * 全局命令与即时搜索面板（CommandPalette，Command 模式）。
 * 通过 `Ctrl+K` / `⌘K` 或 `cqupulse:open-palette` 自定义事件唤起，统一承载全文检索、防抖联想与快捷命令。
 */
import { ref, computed, watch, nextTick, onMounted, onUnmounted } from 'vue'
import { useRouter } from 'vue-router'
import { apiRequest, feedState, setSkin, setMode, clearReadHistoryLocal } from './api.js'

const router = useRouter()

// 响应式状态
const open = ref(false)
const query = ref('')
const inputRef = ref(null)
const loading = ref(false)
// 当前键盘高亮选中的 flatItems 索引
const activeIdx = ref(0)
const suggestions = ref({ terms: [], articles: [] })

// 160ms 防抖定时器，减少频繁击键造成的联想接口请求
let debounceTimer = null

// 声明式快捷命令注册表
// 每项提供中英文 keywords 供混合过滤，执行逻辑封装在 run() 闭包中
const quickActions = [
  { id: 'nav-home', group: '页面导航', label: '前往新闻主页门户', hint: '/', keywords: 'home 主页 首页 新闻', run: () => router.push('/') },
  { id: 'nav-insights', group: '页面导航', label: '前往校园数据洞察', hint: '/insights', keywords: 'insights 洞察 统计 学院 校区 图表', run: () => router.push('/insights') },
  { id: 'nav-me', group: '页面导航', label: '前往个人阅读空间（收藏 / 订阅 / 笔记）', hint: '/me', keywords: 'me 个人 收藏 订阅 笔记 登录', run: () => router.push('/me') },
  { id: 'nav-admin', group: '页面导航', label: '前往爬虫观测与安全控制台', hint: '/admin', keywords: 'admin 爬虫 控制台 采集 安全', run: () => router.push('/admin') },
  { id: 'skin-ed', group: '外观与排版', label: '切换主页为「报刊版 Editorial」', hint: '视图', keywords: 'editorial 报刊 皮肤 视图', run: () => { setSkin('editorial'); router.push('/') } },
  { id: 'skin-mod', group: '外观与排版', label: '切换主页为「卡片版 Modern」', hint: '视图', keywords: 'modern 卡片 视觉 视图', run: () => { setSkin('modern'); router.push('/') } },
  { id: 'skin-cmp', group: '外观与排版', label: '切换主页为「情报版 Compact」', hint: '视图', keywords: 'compact 情报 高频 视图', run: () => { setSkin('compact'); router.push('/') } },
  { id: 'mode-light', group: '外观与排版', label: '切换浅色主题', hint: '☀ 浅色', keywords: 'light 浅色 日间 主题', run: () => setMode('light') },
  { id: 'mode-dark', group: '外观与排版', label: '切换深色主题', hint: '☾ 深色', keywords: 'dark 深色 夜间 暗黑 主题', run: () => setMode('dark') },
  { id: 'mode-sys', group: '外观与排版', label: '切换主题为跟随系统', hint: '◐ 自动', keywords: 'system 自动 跟随 系统 主题', run: () => setMode('system') },
  { id: 'exp-ics', group: '数据与订阅', label: '导出全部校园学术日程 (.ics)', hint: 'RFC 5545', keywords: 'ics 日历 讲座 日程 导出', run: () => { window.location.href = '/api/articles/events.ics' } },
  { id: 'exp-rss', group: '数据与订阅', label: '打开 RSS 2.0 校内新闻订阅源', hint: 'RSS 2.0', keywords: 'rss xml 订阅 聚合', run: () => { window.open('/api/articles/rss.xml', '_blank', 'noopener') } },
  { id: 'exp-csv', group: '数据与订阅', label: '导出安全校内新闻表格 (CSV)', hint: 'UTF-8 BOM', keywords: 'csv excel 表格 导出', run: () => { window.location.href = '/api/articles/export?format=csv' } },
  { id: 'act-clear-read', group: '阅读辅助', label: '清空本地「已读」标记', hint: '本地状态', keywords: 'read 已读 清空 重置', run: () => clearReadHistoryLocal() },
]

// 大小写不敏感匹配内置快捷命令；输入为空时默认展示前 7 项
const filteredActions = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (!q) return quickActions.slice(0, 7)
  return quickActions.filter((a) =>
    a.label.toLowerCase().includes(q) || a.keywords.toLowerCase().includes(q) || a.group.toLowerCase().includes(q)
  ).slice(0, 6)
})

// 扁平化候选项供 ↑/↓ 与 Enter 线性遍历：全文检索 -> 实时新闻联想 -> 快捷命令
const flatItems = computed(() => {
  const list = []
  if (query.value.trim()) {
    list.push({
      type: 'search',
      key: 'search-all',
      label: `全文检索「${query.value.trim()}」`,
      meta: 'Enter 跳转列表',
      run: () => {
        feedState.query = query.value.trim()
        feedState.page = 1
        router.push('/')
      },
    })
  }
  for (const a of (suggestions.value.articles || [])) {
    list.push({
      type: 'article',
      key: `art-${a.id}`,
      label: a.title,
      highlightedTitle: a.highlightedTitle,
      channel: a.channel,
      meta: a.publishedAt,
      run: () => router.push(`/articles/${a.id}`),
    })
  }
  for (const act of filteredActions.value) {
    list.push({
      type: 'action',
      key: act.id,
      label: act.label,
      group: act.group,
      meta: act.hint,
      run: act.run,
    })
  }
  return list
})

// 异步联想与面板控制

/** 拉取热词推荐与匹配文章摘要（空查询返回校园热词与最新文章） */
async function fetchSuggestions(q) {
  loading.value = true
  try {
    const params = new URLSearchParams({ q: q || '', limit: '5' })
    suggestions.value = await apiRequest(`/api/articles/suggest?${params.toString()}`)
  } catch {
    suggestions.value = { terms: [], articles: [] }
  } finally {
    loading.value = false
  }
}

/** 打开面板、刷新联想并在 DOM 更新后聚焦全选输入框 */
function openPalette() {
  open.value = true
  activeIdx.value = 0
  fetchSuggestions(query.value)
  nextTick(() => {
    inputRef.value?.focus()
    inputRef.value?.select()
  })
}

function closePalette() {
  open.value = false
}

// 先关闭浮层再执行动作，避免路由跳转后残留遮罩
function executeItem(item) {
  if (!item) return
  closePalette()
  item.run()
}

function pickTerm(term) {
  query.value = term
  inputRef.value?.focus()
}

// 查询词变化时归零选中索引并以 160ms 防抖请求后端联想
watch(query, (val) => {
  activeIdx.value = 0
  clearTimeout(debounceTimer)
  if (!open.value) return
  debounceTimer = setTimeout(() => fetchSuggestions(val), 160)
})

// 全局键盘与自定义事件监听

/** 拦截 Ctrl/⌘+K 开关面板，开启时处理 Esc / ↑↓ 循环选择 / Enter 执行 */
function onKeydown(ev) {
  if ((ev.ctrlKey || ev.metaKey) && ev.key.toLowerCase() === 'k') {
    ev.preventDefault()
    if (open.value) closePalette()
    else openPalette()
    return
  }
  if (!open.value) return
  if (ev.key === 'Escape') {
    ev.preventDefault()
    closePalette()
  } else if (ev.key === 'ArrowDown') {
    ev.preventDefault()
    if (flatItems.value.length) activeIdx.value = (activeIdx.value + 1) % flatItems.value.length
  } else if (ev.key === 'ArrowUp') {
    ev.preventDefault()
    if (flatItems.value.length) activeIdx.value = (activeIdx.value - 1 + flatItems.value.length) % flatItems.value.length
  } else if (ev.key === 'Enter') {
    ev.preventDefault()
    executeItem(flatItems.value[activeIdx.value])
  }
}

function onCustomOpen() {
  openPalette()
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('cqupulse:open-palette', onCustomOpen)
})

// 卸载时清理防抖定时器与全局事件监听
onUnmounted(() => {
  clearTimeout(debounceTimer)
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('cqupulse:open-palette', onCustomOpen)
})
</script>

<template>
  <!-- 传送至 body 顶层确保覆盖全站导航与正文内容 -->
  <teleport to="body">
    <transition name="cmd-fade">
      <div v-if="open" class="cmd-backdrop" role="dialog" aria-modal="true" aria-label="CQU Pulse 全局命令与搜索面板" @click.self="closePalette">
        <div class="cmd-modal">
          <!-- 顶部搜索输入栏 -->
          <div class="cmd-input-row">
            <span class="cmd-icon" aria-hidden="true">⌕</span>
            <input
              ref="inputRef"
              v-model="query"
              class="cmd-input"
              placeholder="搜索重庆大学新闻、讲座、切换视图或直达功能..."
            />
            <span v-if="loading" class="cmd-spin mono">...</span>
            <button class="cmd-esc mono" @click="closePalette">ESC</button>
          </div>

          <!-- 热词快速联想胶囊栏 -->
          <div v-if="suggestions.terms?.length" class="cmd-terms">
            <span class="cmd-term-label">热词联想：</span>
            <button v-for="t in suggestions.terms" :key="t.term" class="cmd-term-pill" @click="pickTerm(t.term)">
              #{{ t.term }}
            </button>
          </div>

          <!-- 统一候选项列表（全文检索 / 新闻直达 / 快捷命令） -->
          <div class="cmd-list">
            <div v-if="!flatItems.length" class="cmd-empty">未找到匹配的文章或命令</div>
            <button
              v-for="(item, idx) in flatItems"
              :key="item.key"
              class="cmd-item"
              :class="{ active: idx === activeIdx }"
              @mouseenter="activeIdx = idx"
              @click="executeItem(item)"
            >
              <span class="cmd-badge mono" :class="'type-' + item.type">
                {{ item.type === 'article' ? item.channel : (item.type === 'search' ? '检索' : item.group) }}
              </span>
              <!-- highlightedTitle 由后端转义原文后仅包裹安全 <mark> 高亮标签 -->
              <span class="cmd-label" v-if="item.highlightedTitle" v-html="item.highlightedTitle"></span>
              <span class="cmd-label" v-else>{{ item.label }}</span>
              <span class="cmd-meta mono">{{ item.meta }}</span>
            </button>
          </div>

          <!-- 底部键盘操作指引 -->
          <div class="cmd-foot mono">
            <span>↑ ↓ 选择</span>
            <span>↵ 执行</span>
            <span>ESC 关闭</span>
            <span class="cmd-foot-right">CQU Pulse Command Palette · Ctrl+K</span>
          </div>
        </div>
      </div>
    </transition>
  </teleport>
</template>

<style scoped>
/* 遮罩层与居中悬浮面板容器 */
.cmd-backdrop {
  position: fixed;
  inset: 0;
  z-index: 120;
  background: rgba(10, 15, 24, 0.56);
  backdrop-filter: blur(5px);
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 11vh 16px 24px;
}
.cmd-modal {
  width: min(640px, 100%);
  background: var(--surface);
  color: var(--text);
  border: 1px solid var(--border);
  border-radius: 14px;
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.3);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  min-width: 0;
}

/* 搜索输入栏 */
.cmd-input-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 16px;
  border-bottom: 1px solid var(--border);
}
.cmd-icon {
  font-size: 18px;
  color: var(--accent);
  line-height: 1;
}
.cmd-input {
  flex: 1;
  border: none;
  background: transparent;
  outline: none;
  font-size: 15px;
  color: var(--text);
  min-width: 0;
}
.cmd-spin {
  font-size: 12px;
  color: var(--muted);
}
.cmd-esc {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  color: var(--muted);
  border-radius: 6px;
  padding: 2px 7px;
  font-size: 11px;
}

/* 热词联想胶囊栏 */
.cmd-terms {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 8px 16px;
  background: var(--surface-alt);
  border-bottom: 1px solid var(--border);
}
.cmd-term-label {
  font-size: 11.5px;
  color: var(--muted);
}
.cmd-term-pill {
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  border-radius: 999px;
  padding: 2px 9px;
  font-size: 11.5px;
}
.cmd-term-pill:hover {
  border-color: var(--accent);
  color: var(--accent);
}

/* 候选项滚动列表与类型徽标 */
.cmd-list {
  max-height: 360px;
  overflow-y: auto;
  overflow-x: hidden;
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.cmd-empty {
  padding: 28px;
  text-align: center;
  font-size: 13px;
  color: var(--muted);
}
.cmd-item {
  border: none;
  background: transparent;
  width: 100%;
  max-width: 100%;
  min-width: 0;
  overflow: hidden;
  text-align: left;
  padding: 9px 10px;
  border-radius: 8px;
  display: flex;
  align-items: center;
  gap: 10px;
  color: var(--text);
  font-size: 13.5px;
  box-sizing: border-box;
}
.cmd-item.active {
  background: var(--accent-bg);
}
.cmd-badge {
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  background: var(--surface-alt);
  color: var(--muted);
  white-space: nowrap;
  flex-shrink: 0;
}
.cmd-badge.type-article {
  background: var(--secondary-bg);
  color: var(--secondary);
}
.cmd-badge.type-search {
  background: var(--accent);
  color: #fff;
}
.cmd-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 500;
}
.cmd-meta {
  font-size: 11.5px;
  color: var(--muted);
  white-space: nowrap;
  flex-shrink: 0;
}

/* 底部快捷键图例与淡入淡出过渡 */
.cmd-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  padding: 9px 16px;
  border-top: 1px solid var(--border);
  background: var(--surface-alt);
  font-size: 11px;
  color: var(--muted);
}
.cmd-foot-right {
  margin-left: auto;
}
.cmd-fade-enter-active, .cmd-fade-leave-active { transition: opacity 0.14s ease; }
.cmd-fade-enter-from, .cmd-fade-leave-to { opacity: 0; }
</style>
