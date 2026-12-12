<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import BrandMark from './BrandMark.vue'
import TopSearch from './TopSearch.vue'
import { accountHome, api, readableError, session, signOut } from './api.js'
import { feedback } from './feedback.js'
import { connectLive, useLiveUpdates } from './live-updates.js'
import { requestKey } from './request-key.js'

const route = useRoute()
const router = useRouter()
const themes = [
  ['light', '浅色', 'light_mode'],
  ['dark', '深色', 'dark_mode'],
  ['system', '跟随系统', 'desktop_windows'],
]
const palettes = [
  ['blue', '湛蓝'],
  ['green', '青绿'],
  ['red', '莓红'],
  ['pixel', '像素紫'],
]
const system = matchMedia('(prefers-color-scheme: dark)')
function readSetting(key, choices, fallback) {
  try {
    const saved = localStorage.getItem(key)
    if (choices.some(([value]) => value === saved)) return saved
  } catch {
    // 禁用浏览器存储时使用默认设置，当前页面仍可切换。
  }
  return fallback
}
const preference = ref(readSetting('campusloop4-theme', themes, 'system'))
const palette = ref(readSetting('campusloop4-palette', palettes, 'blue'))
const themeMenu = ref()
const paletteMenu = ref()
const accountMenu = ref()
const palettePanel = ref()
const info = ref('')
const headerHidden = ref(false)
const inWorkspace = computed(() => Boolean(session.account) && route.path !== '/login')
const member = computed(() => session.account?.kind === 'MEMBER')
const hasUnread = ref(false)
const nav = computed(() => {
  switch (session.account?.kind) {
    case 'MEMBER':
      return [
        ['/market', '闲置集市', 'storefront', true],
        ['/messages', '消息', 'forum', true],
        ['/favorites', '我的收藏', 'favorite'],
        ['/orders', '我的交易', 'shopping_bag', true],
        ['/mine', '我的发布', 'inventory_2'],
        ['/account', '个人中心', 'account_circle', true],
      ]
    case 'ADMIN':
      return [
        ['/admin', '管理总览', 'shield'],
        ['/review', '商品审核', 'task_alt'],
        ['/governance', '账号与权限', 'person'],
        ['/audit', '审计记录', 'history'],
        ['/operations', '运行中心', 'settings'],
        ['/exports', '导出任务', 'description'],
      ]
    case 'REVIEWER':
      return [['/review', '商品审核', 'task_alt']]
    default:
      return []
  }
})

const currentTheme = computed(() => themes.find(([value]) => value === preference.value) ?? themes[2])
const currentPalette = computed(() => palettes.find(([value]) => value === palette.value)[1])
watch(() => route.path, () => {
  headerHidden.value = false
  for (const menu of [themeMenu.value, paletteMenu.value, accountMenu.value]) closeMenu(menu)
})
let scrollOrigin = 0
let scrollFrame = 0
function trackHeader() {
  if (scrollFrame || !inWorkspace.value) return
  scrollFrame = requestAnimationFrame(() => {
    scrollFrame = 0
    const top = Math.max(0, window.scrollY)
    // 聚合几像素内的滚动，避免触摸板微动导致顶栏来回闪烁。
    if (top < 20 || document.activeElement?.matches('.top-search input[aria-expanded="true"]')) headerHidden.value = false
    else if (top - scrollOrigin > 12 && top > 100) headerHidden.value = true
    else if (scrollOrigin - top > 8) headerHidden.value = false
    else return
    scrollOrigin = top
  })
}
function applyTheme() {
  const root = document.documentElement
  const mode = preference.value === 'dark' || (preference.value === 'system' && system.matches) ? 'dark' : 'light'
  if (root.dataset.theme !== mode) root.dataset.theme = mode
  if (root.dataset.palette !== palette.value) root.dataset.palette = palette.value
}
function saveSetting(key, value) {
  try {
    localStorage.setItem(key, value)
  } catch {
    // 本次页面内继续应用所选外观。
  }
}
function selectTheme(value) {
  preference.value = value
  saveSetting('campusloop4-theme', value)
  applyTheme()
  closeMenu(themeMenu.value, true)
}

function closeMenu(menu, returnFocus = false) {
  if (!menu?.open) return
  menu.open = false
  if (returnFocus) menu.querySelector('summary').focus()
}
function closeOutside(event) {
  for (const menu of [themeMenu.value, paletteMenu.value, accountMenu.value]) {
    if (menu?.open && !menu.contains(event.target)) closeMenu(menu)
  }
}
async function enterPalette() {
  paletteMenu.value.open = true
  await nextTick()
  palettePanel.value?.querySelector('[aria-pressed="true"]')?.focus()
}
function paletteKeys(event) {
  const buttons = Array.from(palettePanel.value.querySelectorAll('button'))
  const current = buttons.indexOf(document.activeElement)
  const index = {
    ArrowUp: (current + buttons.length - 1) % buttons.length,
    ArrowDown: (current + 1) % buttons.length,
    Home: 0,
    End: buttons.length - 1,
  }[event.key]
  if (index === undefined) return
  event.preventDefault()
  buttons[index].focus()
}
function selectPalette(value) {
  palette.value = value
  saveSetting('campusloop4-palette', value)
  applyTheme()
  closeMenu(paletteMenu.value, true)
}
applyTheme()

async function logout() {
  closeMenu(accountMenu.value)
  info.value = ''
  try {
    await signOut()
    await router.replace('/login')
  } catch (error) {
    info.value = readableError(error)
  }
}
const tab = requestKey()
let sequence = 0
let pageOpen = true
let heartbeat
let unreadTimer
let unreadRequest
async function refreshUnread() {
  // | document.hidden) return|在线登记只由可见的校园账号标签页主动维持，离开时由关闭信号或超时收敛。
  if (!member.value || document.hidden) return
  unreadRequest?.abort()
  const pending = new AbortController()
  unreadRequest = pending
  try {
    const result = await api('/me/unread', { signal: pending.signal })
    if (!pending.signal.aborted) hasUnread.value = result.unread
  } catch {
    // 短暂断线时保留上一次的提醒状态，恢复连接后重新读取。
  }
}
useLiveUpdates(refreshUnread)
function presence(active) {
  if (!session.account || !session.token) return
  api('/session/activity', {
    method: 'POST',
    body: { tab, sequence: ++sequence, active },
    keepalive: !active,
  }).catch(() => {})
}
function pulse() {
  if (pageOpen) presence(true)
}
function leavePage() {
  pageOpen = false
  presence(false)
}
function returnToPage() {
  pageOpen = true
  pulse()
}
function resumeVisible() {
  if (!document.hidden) {
    pulse()
    refreshUnread()
  }
}
const liveAccount = computed(() => member.value ? session.account.id : null)
function resumeNetwork() {
  // 浏览器切回在线时主动重建推送，让断线期间的消息从游标处补齐。
  connectLive(liveAccount.value)
  pulse()
}
function pauseNetwork() {
  connectLive(null)
}
watch(() => [session.account?.id, session.token], pulse)
watch(liveAccount, (account) => {
  unreadRequest?.abort()
  hasUnread.value = false
  connectLive(account)
  refreshUnread()
}, { immediate: true })

onMounted(() => {
  system.addEventListener('change', applyTheme)
  window.addEventListener('scroll', trackHeader, { passive: true })
  window.addEventListener('pagehide', leavePage)
  window.addEventListener('pageshow', returnToPage)
  window.addEventListener('online', resumeNetwork)
  window.addEventListener('offline', pauseNetwork)
  document.addEventListener('visibilitychange', resumeVisible)
  document.addEventListener('pointerdown', closeOutside)
  heartbeat = setInterval(pulse, 10000)
  unreadTimer = setInterval(refreshUnread, 15000)
  pulse()
})
onUnmounted(() => {
  connectLive(null)
  system.removeEventListener('change', applyTheme)
  window.removeEventListener('scroll', trackHeader)
  window.removeEventListener('pagehide', leavePage)
  window.removeEventListener('pageshow', returnToPage)
  window.removeEventListener('online', resumeNetwork)
  window.removeEventListener('offline', pauseNetwork)
  document.removeEventListener('visibilitychange', resumeVisible)
  document.removeEventListener('pointerdown', closeOutside)
  clearInterval(heartbeat)
  clearInterval(unreadTimer)
  unreadRequest?.abort()
  if (pageOpen) leavePage()
  cancelAnimationFrame(scrollFrame)
})
</script>

<template>
  <header class="topbar" :class="{ 'topbar-auth': !inWorkspace, 'topbar-away': headerHidden }"
    @focusin="headerHidden = false">
    <RouterLink class="brand" :to="accountHome()">
      <BrandMark width="42" height="42" />
      <span><strong>CampusLoop</strong><small>校园二手交易</small></span>
    </RouterLink>
    <TopSearch v-if="member && inWorkspace" @activate="headerHidden = false" />
    <div class="top-actions">
      <details ref="themeMenu" name="header-menus" class="theme-menu" @keydown.esc.prevent="closeMenu(themeMenu, true)">
        <summary
          class="icon-button appearance-trigger"
          :aria-label="`外观：${currentTheme[1]}`"
        >
          <Icon :name="currentTheme[2]" />
        </summary>
        <div class="theme-list">
          <button
            v-for="[value, label, icon] in themes"
            :key="value"
            type="button"
            :aria-pressed="value === preference"
            @click="selectTheme(value)"
          >
            <Icon :name="icon" />{{ label }}<Icon v-if="value === preference" name="check" />
          </button>
        </div>
      </details>
      <details ref="paletteMenu" name="header-menus" class="theme-menu palette-menu"
        @keydown.esc.prevent="closeMenu(paletteMenu, true)">
        <summary class="icon-button appearance-trigger palette-trigger" aria-label="主题切换"
          :title="`主题切换 · ${currentPalette}`" @keydown.down.prevent="enterPalette">
          <Icon name="palette" />
        </summary>
        <div ref="palettePanel" class="theme-list palette-panel" role="group" aria-label="主题切换" @keydown="paletteKeys">
          <button v-for="[value, label] in palettes" :key="value" type="button"
            :aria-pressed="palette === value" @click="selectPalette(value)">
            <span class="palette-swatch" :data-swatch="value" aria-hidden="true"></span>{{ label }}
            <Icon v-if="palette === value" class="palette-check" name="check" />
          </button>
        </div>
      </details>
      <details v-if="inWorkspace" ref="accountMenu" name="header-menus" class="theme-menu account-menu"
        @keydown.esc.prevent="closeMenu(accountMenu, true)">
        <summary class="avatar" aria-label="账号菜单">
          {{ session.account.initial }}
        </summary>
        <div class="theme-list account-panel" @click="$event.target.closest('a') && closeMenu(accountMenu)">
          <div class="account-menu-label"><strong>{{ session.account.name }}</strong>
            <span>{{ member ? session.account.campus : session.account.role }}</span>
          </div>
          <RouterLink v-if="member" to="/account"><Icon name="account_circle" /> 个人中心</RouterLink>
          <RouterLink v-if="member" to="/settings"><Icon name="edit" /> 资料设置</RouterLink>
          <RouterLink v-if="member" to="/addresses"><Icon name="location_on" /> 地址管理</RouterLink>
          <RouterLink v-if="member" to="/hidden"><Icon name="visibility" /> 不感兴趣的商品</RouterLink>
          <RouterLink to="/help"><Icon name="help_outline" /> 使用帮助</RouterLink>
          <button type="button" @click="logout"><Icon name="logout" /> 退出登录</button>
        </div>
      </details>
    </div>
  </header>
  <p v-if="info" class="notice site-notice" role="alert">{{ info }}</p>
  <div v-if="inWorkspace" class="workspace">
    <nav class="rail" aria-label="主要导航">
      <RouterLink v-for="[path, label, icon, mobile] in nav" :key="path" :to="path"
        :class="{ 'rail-mobile': mobile || !member }"
        :aria-label="path === '/messages' && hasUnread ? '消息，有未读' : undefined"
        ><span class="rail-icon"><Icon :name="icon" />
          <i v-if="path === '/messages' && hasUnread" class="rail-unread" aria-hidden="true"></i>
        </span><span>{{ label }}</span></RouterLink
      >
      <RouterLink class="rail-help" to="/help"><span class="rail-icon"><Icon name="help_outline" /></span>使用帮助</RouterLink>
    </nav>
    <main class="workspace-content" id="main"><RouterView /></main>
  </div>
  <main v-else id="main"><RouterView /></main>
  <div class="feedback-stack">
    <div role="status">
      <p v-if="feedback?.type === 'success'" class="feedback-toast"><Icon name="check_circle" />{{ feedback.message }}</p>
    </div>
    <div role="alert">
      <p v-if="feedback?.type === 'error'" class="feedback-toast feedback-error"><Icon name="error_outline" />{{ feedback.message }}</p>
    </div>
  </div>
</template>
