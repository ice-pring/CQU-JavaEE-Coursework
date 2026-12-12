<script setup>
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import PresenceBadge from './PresenceBadge.vue'
import NotificationsPane from './NotificationsPane.vue'
import PickupMeetingCard from './PickupMeetingCard.vue'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'
import { requestKey } from './request-key.js'
import { liveConnected, useLiveUpdates } from './live-updates.js'

const router = useRouter()
const route = useRoute()
const inbox = ref(null)
const noticeSummary = ref(null)
const noticeError = ref('')
const thread = ref(null)
const stream = ref()
const error = ref('')
const body = ref('')
const busy = ref(false)
const composer = ref()
const attachment = ref(null)
const attachmentDialog = ref()
const preview = ref(null)
const tray = ref('')
const clock = ref(Date.now())
const retracting = ref(0)
const reediting = ref(0)
const messageMenu = ref(null)
const menuElement = ref()
const emojis = ['😊', '👍', '👌', '🤝', '🙏', '😄', '🎉', '❤️', '📍', '📦', '🕒', '👋']
const phrases = ['你好，请问还在吗？', '方便发一张实拍图吗？', '想确认一下使用痕迹。', '方便在哪儿见面交接？', '我快到了。', '谢谢，交易愉快！']
const search = ref('')
const unread = ref(false)
const page = ref(1)
const selecting = ref(false)
const checked = ref({})
const deleting = ref(false)
const deleteDialog = ref()
const deleteError = ref('')
const selected = computed(() => Number(route.params.id || 0))
const source = computed(() => (route.query.order ? 'order' : 'listing'))
const sourceId = computed(() => Number(route.query.order || route.query.listing || 0))
const isOpen = computed(() => selected.value > 0 || sourceId.value > 0)
const noticesOpen = computed(() => route.query.pane === 'notices' && !isOpen.value)
const meetingOrder = computed(() => source.value === 'order' ? sourceId.value : thread.value?.orderId ?? 0)
const menuItem = computed(() => thread.value?.messages.find(item =>
  item.sequence === messageMenu.value?.sequence && canRecall(item)))
let previousMessage
let listRequest
let threadRequest
let noticeRequest
let timer
let clockTimer
let readThrough = 0
let refreshingThread = false
let queuedThread = false
let loadingOlder = false
let lastRefresh = 0
let pressTimer
let pressStart
let consumedPress

function mergeMessages(history, incoming, deletedThrough) {
  // 同一序号只保留一条。重连、翻页或旧服务返回完整记录时，均可按序合并。
  const items = new Map(history.filter(item => item.sequence > deletedThrough)
    .map(item => [item.sequence, item]))
  const now = Date.now()
  for (const item of incoming) {
    if (item.sequence <= deletedThrough) continue
    const previous = items.get(item.sequence)
    if (previous && previous.body === item.body && previous.attachment === item.attachment &&
        previous.read === item.read && previous.retracted === item.retracted &&
        (previous.editUntil > now) === (item.editMillis > 0)) continue
    items.set(item.sequence, { ...item, retractUntil: item.retractMillis > 0 ? now + item.retractMillis : 0,
      editUntil: item.editMillis > 0 ? now + item.editMillis : 0 })
  }
  return [...items.values()].sort((a, b) => a.sequence - b.sequence)
}

function updateThread(data, messages) {
  const current = thread.value
  const first = messages[0]?.sequence ?? 0
  const next = { ...data, first, hasOlder: first > (data.deletedThrough ?? 0) + 1 }
  const sameMessages = current?.messages?.length === messages.length &&
    current.messages.every((item, index) => item === messages[index])
  if (!sameMessages || Object.keys(next).some(key => key !== 'presence' && next[key] !== current[key])) {
    thread.value = { ...next, messages }
  }
}

function applySnapshot(data) {
  const { messages = [], ...details } = data
  // 快照也可能来自旧版接口。只替换它覆盖的区间，保留手动展开的更早记录。
  const existing = thread.value?.messages ?? []
  const first = messages[0]?.sequence ?? 0
  const latest = new Set(messages.map(item => item.sequence))
  const retained = existing.filter(item => item.sequence < first || latest.has(item.sequence))
  updateThread(details, mergeMessages(retained, messages, data.deletedThrough ?? 0))
}

// 按用户真正看到的消息序号标记读到哪里，保留随后到达的未读消息。
function markRead(id, through) {
  // 只回执当前可见会话已拉取到的序号，后台标签页保留未读提醒。
  if (!id || through <= readThrough || document.hidden) return
  readThrough = through
  api(`/conversations/${id}/read`, { method: 'POST', body: { through } }).catch(() => {
    if (id === selected.value && readThrough === through) readThrough = 0
  })
}

async function list() {
  listRequest?.abort()
  const pending = new AbortController()
  listRequest = pending
  const params = new URLSearchParams({ q: search.value, unread: unread.value, page: page.value })
  try {
    const data = await api(`/conversations?${params}`, { signal: pending.signal })
    if (listRequest === pending) inbox.value = data
  } catch (failure) {
    if (failure.name !== 'AbortError' && !inbox.value) error.value = readableError(failure)
  }
}

async function loadNoticeSummary() {
  noticeRequest?.abort()
  const pending = new AbortController()
  noticeRequest = pending
  try {
    const data = await api('/me/notifications', { signal: pending.signal })
    noticeSummary.value = data
    noticeError.value = ''
  } catch (failure) {
    if (failure.name !== 'AbortError' && !noticeSummary.value) noticeError.value = readableError(failure)
  }
}

function toBottom() {
  if (stream.value) stream.value.scrollTop = stream.value.scrollHeight
}

function nearBottom() {
  const log = stream.value
  return !log || log.scrollHeight - log.scrollTop - log.clientHeight < 60
}

watch(tray, () => {
  if (nearBottom()) nextTick(toBottom)
})

function find() {
  if (page.value !== 1) page.value = 1
  else list()
}

function conversationLocation(id) {
  // 同一商品可以有多笔历史订单，从订单进入时沿用指定订单的预约卡。
  return { path: `/messages/${id}`, query: source.value === 'order' ? { order: sourceId.value } : {} }
}

async function load(silent = false) {
  if (!isOpen.value) return
  threadRequest?.abort()
  const pending = new AbortController()
  threadRequest = pending
  const id = selected.value
  try {
    const url = id
      ? `/conversations/${id}`
      : `/conversations/context?source=${source.value}&sourceId=${sourceId.value}`
    const data = await api(url, { signal: pending.signal })
    if (threadRequest !== pending) return
    if (!id && data.existing) {
      await router.replace(conversationLocation(data.existing))
      return
    }
    const atBottom = nearBottom()
    const changed = !thread.value || data.lastSequence !== thread.value.lastSequence
    applySnapshot(data)
    if (changed && atBottom) {
      await nextTick()
      toBottom()
    }
    markRead(id, data.through ?? 0)
  } catch (failure) {
    if (failure.name !== 'AbortError' && !silent) error.value = readableError(failure)
  } finally {
    if (threadRequest === pending) {
      threadRequest = undefined
      flushUpdate()
    }
  }
}

async function catchUp(scrollToLatest = false) {
  if (!selected.value || document.hidden) return
  if (threadRequest) {
    queuedThread = true
    return
  }
  const id = selected.value
  if (!thread.value) return load(true)
  refreshingThread = true
  const pending = new AbortController()
  threadRequest = pending
  try {
    let cursor = thread.value.lastSequence ?? 0
    // 浏览旧记录时保留滚动位置，贴近底部或主动发送时跟随最新消息。
    const followLatest = scrollToLatest || nearBottom()
    let appended = false
    let more
    do {
      const data = await api(`/conversations/${id}?after=${cursor}`, { signal: pending.signal })
      if (threadRequest !== pending || id !== selected.value) return
      if (!Number.isSafeInteger(data.cursor)) {
        // 旧版详情接口会忽略 after 并返回快照，不能把整页当成新增消息。
        appended = data.lastSequence > cursor
        applySnapshot(data)
        cursor = data.lastSequence
        break
      }
      const revoked = new Set(data.retracted)
      const now = Date.now()
      const { messages, ...details } = thread.value
      const retained = messages.map(item => {
        if (revoked.has(item.sequence) && !item.retracted) {
          const remaining = data.editableRetractions?.[item.sequence] ?? 0
          return { ...item, retracted: true, retractUntil: 0, editUntil: remaining > 0 ? now + remaining : 0,
            body: '', attachment: undefined }
        }
        const read = item.own && item.sequence <= data.counterpartRead
        return read === item.read ? item : { ...item, read }
      })
      if (preview.value && (revoked.has(preview.value.sequence) || preview.value.sequence <= data.deletedThrough)) {
        if (attachmentDialog.value?.open) attachmentDialog.value.close()
      }
      const items = mergeMessages(retained, data.messages, data.deletedThrough)
      updateThread({ ...details, lastSequence: data.cursor, deletedThrough: data.deletedThrough,
        canSend: data.canSend, sendReason: data.sendReason, counterpartRead: data.counterpartRead,
        orderId: data.orderId ?? details.orderId }, items)
      appended ||= data.messages.some(item => item.sequence > cursor)
      more = data.more && data.cursor > cursor
      cursor = data.cursor
    } while (more && threadRequest === pending && id === selected.value)
    if (appended && followLatest) {
      await nextTick()
      if (threadRequest === pending) toBottom()
    }
    markRead(id, cursor)
  } catch (failure) {
    if (failure.name !== 'AbortError' && failure.status === 400) await load(true)
  } finally {
    if (threadRequest === pending) threadRequest = undefined
    refreshingThread = false
    flushUpdate()
  }
}

function flushUpdate() {
  if (queuedThread && !threadRequest && !refreshingThread) {
    queuedThread = false
    catchUp()
  }
}

function refresh() {
  if (document.hidden) return
  lastRefresh = Date.now()
  list()
  catchUp()
  loadNoticeSummary()
}
useLiveUpdates(kinds => {
  if (kinds.has('sync') || kinds.has('conversation') || kinds.has('order')) refresh()
  else if (kinds.has('inbox') && !document.hidden) loadNoticeSummary()
})

function scheduleMessageExpiry() {
  // 按最近一条撤回或重编的截止时间唤醒，空闲会话无需逐秒刷新。
  clearTimeout(clockTimer)
  clock.value = Date.now()
  let next = Infinity
  for (const item of thread.value?.messages ?? []) {
    if (item.retractUntil > clock.value) next = Math.min(next, item.retractUntil)
    if (item.editUntil > clock.value) next = Math.min(next, item.editUntil)
  }
  if (Number.isFinite(next)) clockTimer = setTimeout(scheduleMessageExpiry, next - clock.value)
}

watch(() => thread.value?.messages, scheduleMessageExpiry)

watch(
  [selected, sourceId, source],
  () => {
    threadRequest?.abort()
    queuedThread = false
    closeMessageMenu()
    stopPress()
    consumedPress = undefined
    clearAttachment()
    tray.value = ''
    if (attachmentDialog.value?.open) attachmentDialog.value.close()
    readThrough = 0
    thread.value = null
    body.value = error.value = ''
    previousMessage = null
    load()
  },
  { immediate: true },
)
watch([unread, page], list, { immediate: true })
watch([unread, page], () => { checked.value = {} })
loadNoticeSummary()
timer = setInterval(() => {
  if (!liveConnected.value || Date.now() - lastRefresh >= 60000) refresh()
}, 12000)
document.addEventListener('visibilitychange', refresh)
document.addEventListener('pointerdown', dismissOutsideMenu)
window.addEventListener('resize', closeMessageMenu)
onUnmounted(() => {
  clearInterval(timer)
  clearTimeout(clockTimer)
  document.removeEventListener('visibilitychange', refresh)
  document.removeEventListener('pointerdown', dismissOutsideMenu)
  window.removeEventListener('resize', closeMessageMenu)
  stopPress()
  queuedThread = false
  clearAttachment()
  listRequest?.abort()
  threadRequest?.abort()
  noticeRequest?.abort()
})

async function send() {
  const message = body.value.trim()
  const file = attachment.value
  if ((!message && !file) || busy.value) return
  busy.value = true
  error.value = ''
  const id = selected.value
  const origin = route.fullPath
  try {
    let url = id ? `/conversations/${id}` : '/conversations'
    let payload
    if (file) {
      payload = new FormData()
      payload.append('photo', file.file)
      payload.append('key', file.key)
      if (!id) {
        payload.append('source', source.value)
        payload.append('sourceId', String(sourceId.value))
      }
      url += '/attachments'
    } else {
      if (previousMessage?.body !== message) previousMessage = { body: message, key: requestKey() }
      payload = { ...previousMessage, ...(id ? {} : { source: source.value, sourceId: sourceId.value }) }
      if (id) url += '/messages'
    }
    const result = await api(url, { method: 'POST', body: payload })
    if (origin !== route.fullPath) return
    if (file) clearAttachment()
    else {
      body.value = ''
      previousMessage = null
    }
    tray.value = ''
    if (!id) await router.replace(conversationLocation(result.thread))
    else {
      toBottom()
      await catchUp(true)
    }
    list()
  } catch (failure) {
    // 发送期间可以离开会话，失败提示只还给提交消息的会话。
    if (origin === route.fullPath) error.value = readableError(failure)
  } finally {
    busy.value = false
    flushUpdate()
  }
}

function clearAttachment() {
  if (attachment.value) URL.revokeObjectURL(attachment.value.url)
  attachment.value = null
}
function chooseAttachment(event) {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file) return
  const video = /\.(mp4|webm)$/i.test(file.name)
  const image = /\.(jpg|jpeg|png)$/i.test(file.name)
  if ((!video && !image) || !file.size || file.size > (video ? 20 : 5) * 1024 * 1024) {
    error.value = '请选择JPEG或PNG图片（5 MB内），或MP4、WebM视频（20 MB内）。'
    return
  }
  clearAttachment()
  error.value = ''
  tray.value = ''
  attachment.value = { file, video, url: URL.createObjectURL(file), key: requestKey() }
}

async function insertPhrase(text) {
  const field = composer.value
  const start = field.selectionStart
  const end = field.selectionEnd
  if (body.value.length - end + start + text.length > 1000) return
  body.value = body.value.slice(0, start) + text + body.value.slice(end)
  tray.value = ''
  await nextTick()
  field.focus()
  field.setSelectionRange(start + text.length, start + text.length)
}

function viewAttachment(item) {
  preview.value = item
  attachmentDialog.value.showModal()
}

function canRecall(item) {
  return item.own && !item.retracted && item.retractUntil > clock.value
}

async function openMessageMenu(item, x, y, anchor) {
  if (!canRecall(item)) return
  const position = { sequence: item.sequence, x, y, anchor }
  messageMenu.value = position
  await nextTick()
  if (messageMenu.value?.sequence !== item.sequence || !menuElement.value) return
  const { width, height } = menuElement.value.getBoundingClientRect()
  messageMenu.value.x = Math.max(8, Math.min(x, window.innerWidth - width - 8))
  messageMenu.value.y = Math.max(8, Math.min(y, window.innerHeight - height - 8))
  menuElement.value.querySelector('button').focus({ preventScroll: true })
}

function showMessageMenu(item, event) {
  const keyboard = event.type === 'keydown'
  if (!canRecall(item) || (keyboard && event.key !== 'ContextMenu' && !(event.shiftKey && event.key === 'F10'))) return
  event.preventDefault()
  stopPress()
  const anchor = event.target.closest('.message-text, .message-attachment') ?? event.currentTarget
  const direction = anchor.getBoundingClientRect()
  openMessageMenu(item, event.clientX || direction.left, event.clientY || direction.bottom, anchor)
}

function closeMessageMenu() {
  messageMenu.value = null
}

function escapeMessageMenu() {
  messageMenu.value?.anchor.focus({ preventScroll: true })
  closeMessageMenu()
}

function dismissOutsideMenu(event) {
  if (menuElement.value && !menuElement.value.contains(event.target)) closeMessageMenu()
}

// 触摸按住可撤回的消息才启动菜单计时，滑动聊天记录会取消这次操作。
function startPress(item, event) {
  const anchor = event.target.closest('.message-text, .message-attachment')
  if (event.pointerType !== 'touch' || !anchor || !canRecall(item)) return
  consumedPress = undefined
  const { clientX: x, clientY: y } = event
  pressStart = { x, y }
  pressTimer = setTimeout(() => {
    consumedPress = item.sequence
    openMessageMenu(item, x, y, anchor)
  }, 500)
}

function movePress(event) {
  if (pressStart && Math.hypot(event.clientX - pressStart.x, event.clientY - pressStart.y) > 10) stopPress()
}

function stopPress() {
  clearTimeout(pressTimer)
  pressStart = undefined
}

function suppressPressClick(item, event) {
  // 长按已打开消息菜单，拦下松手产生的合成点击，避免同时打开附件。
  if (consumedPress !== item.sequence) return
  consumedPress = undefined
  event.preventDefault()
  event.stopPropagation()
}

async function retract(item) {
  if (retracting.value || !canRecall(item)) return
  closeMessageMenu()
  const id = selected.value
  retracting.value = item.sequence
  try {
    await api(`/conversations/${id}/messages/${item.sequence}/retract`, { method: 'POST' })
    if (id === selected.value) catchUp()
  } catch (failure) {
    if (id === selected.value) error.value = readableError(failure)
  } finally {
    retracting.value = 0
  }
}

async function editAgain(item) {
  if (reediting.value || item.editUntil <= Date.now()) return
  const id = selected.value
  reediting.value = item.sequence
  try {
    const draft = await api(`/conversations/${id}/messages/${item.sequence}/draft`)
    // | !composer.value)|恢复草稿是异步的，切到其他会话后丢弃这次响应，保护那里的输入。
    if (id !== selected.value || !composer.value) return
    // 已输入的草稿保留在前面，恢复的正文另起一行。
    const existing = body.value
    const content = existing && existing !== draft.body ? `${existing}\n${draft.body}` : draft.body
    if (content.length > 1000) {
      error.value = '合并后超过1000字。请先发送或缩短正在编辑的草稿。'
      return
    }
    error.value = ''
    tray.value = ''
    body.value = content
    await nextTick()
    if (id !== selected.value) return
    composer.value?.focus()
    composer.value?.setSelectionRange(content.length, content.length)
  } catch (failure) {
    if (id === selected.value) error.value = readableError(failure)
  } finally {
    reediting.value = 0
  }
}

function enterMessage(event) {
  if (event.shiftKey || event.isComposing || event.keyCode === 229) return
  event.preventDefault()
  send()
}

function toggleConversation(item, selected) {
  if (selected) checked.value[item.id] = item.lastSequence
  else delete checked.value[item.id]
}

async function deleteConversations() {
  const count = Object.keys(checked.value).length
  if (deleting.value || !count) return
  deleting.value = true
  deleteError.value = ''
  try {
    await api('/conversations/delete', { method: 'POST', body: { selection: checked.value } })
    const closedThread = selected.value in checked.value
    checked.value = {}
    selecting.value = false
    deleteDialog.value.close()
    showFeedback(`已删除 ${count} 个会话`)
    if (closedThread) await router.replace('/messages')
    await list()
  } catch (failure) {
    deleteError.value = readableError(failure)
  } finally {
    deleting.value = false
  }
}

// 向上加载时补入历史记录，并按新增高度补偿滚动位置。
async function older() {
  if (loadingOlder) return
  loadingOlder = true
  const id = selected.value
  const before = thread.value.first
  try {
    const data = await api(`/conversations/${id}?before=${before}`)
    if (selected.value !== id || thread.value?.first !== before) return
    const height = stream.value.scrollHeight
    const { messages, ...details } = thread.value
    updateThread(details, mergeMessages(messages, data.messages, details.deletedThrough))
    await nextTick()
    if (selected.value === id && stream.value) stream.value.scrollTop += stream.value.scrollHeight - height
  } catch (failure) {
    if (selected.value === id) error.value = readableError(failure)
  } finally {
    loadingOlder = false
  }
}
</script>

<template>
  <div class="message-page">
    <div class="heading-row message-page-title">
      <h1>消息</h1>
    </div>
    <div class="message-layout" :class="{ 'thread-open': isOpen || noticesOpen, 'chat-open': isOpen }">
      <aside class="message-sidebar" aria-label="会话列表">
        <RouterLink class="contact-row notice-contact" active-class="notice-route"
          :class="{ 'notice-selected': noticesOpen }" :aria-current="noticesOpen ? 'page' : undefined"
          :to="{ path: '/messages', query: { pane: 'notices' } }">
          <span class="avatar"><Icon name="notifications" /></span>
          <span class="contact-details"><strong>通知</strong><small>{{ noticeSummary?.messages[0]?.title || (noticeSummary ? '暂时没有通知' : '查看交易和审核进展') }}</small></span>
          <span v-if="noticeSummary?.unreadTotal" class="unread-badge">{{ noticeSummary.unreadTotal > 99 ? '99+' : noticeSummary.unreadTotal }}</span>
        </RouterLink>
        <form class="search" @submit.prevent="find">
          <Icon name="search" /><input
            v-model="search"
            placeholder="搜索会话商品"
            maxlength="80"
            aria-label="搜索会话"
          /><button type="submit">搜索</button>
        </form>
        <div class="conversation-filter">
          <label class="unread-switch"><input v-model="unread" type="checkbox" /> 只看未读</label>
          <button class="text-action" type="button" :aria-pressed="selecting"
            @click="selecting = !selecting; checked = {}">{{ selecting ? '取消多选' : '多选' }}</button>
        </div>
        <p v-if="inbox && !inbox.items.length" class="empty">暂无会话。</p>
        <div v-for="item in inbox?.items || []" :key="item.id" class="conversation-entry">
          <input v-if="selecting" type="checkbox" :aria-label="`选择与${item.peerName}关于${item.title}的会话`"
            :checked="item.id in checked" @change="toggleConversation(item, $event.target.checked)" />
          <RouterLink class="avatar" :to="`/members/${item.peerId}`" :aria-label="`查看${item.peerName}的主页`">{{ item.peerInitial }}</RouterLink>
          <RouterLink class="contact-row" :to="`/messages/${item.id}`">
            <span class="contact-details">
              <span class="contact-title"><strong>{{ item.peerName }}</strong><time>{{ item.time }}</time></span>
              <small>{{ item.title }}</small>
              <small class="message-preview">{{ item.preview }}</small>
            </span>
            <span v-if="item.unread" class="unread-badge">{{ item.unread > 99 ? '99+' : item.unread }}</span>
          </RouterLink>
        </div>
        <div v-if="selecting" class="conversation-filter">
          <span class="subtle">已选 {{ Object.keys(checked).length }} 项</span>
          <button class="button danger-action" type="button" :disabled="!Object.keys(checked).length"
            @click="deleteError = ''; deleteDialog.showModal()">删除</button>
        </div>
        <div v-if="inbox?.pages > 1" class="paging">
          <button class="button" :disabled="page <= 1" @click="page--">上一页</button
          ><button class="button" :disabled="page >= inbox.pages" @click="page++">下一页</button>
        </div>
      </aside>
      <section class="thread" :class="{ 'notice-thread': noticesOpen }" :aria-label="noticesOpen ? '通知内容' : '会话内容'">
        <RouterLink v-if="noticesOpen || (isOpen && !thread)" class="back-link chat-back" to="/messages"
          ><Icon name="arrow_back" /> 会话列表</RouterLink
        >
        <p v-if="noticesOpen && noticeError" class="notice" role="alert">{{ noticeError }}</p>
        <NotificationsPane v-if="noticesOpen && !noticeError" :summary="noticeSummary" @changed="loadNoticeSummary" />
        <p v-if="!noticesOpen && error" class="notice" role="alert">{{ error }}</p>
        <p v-if="!isOpen && !noticesOpen" class="empty">选择一条会话，或查看通知。</p>
        <template v-if="thread">
          <header class="thread-top">
            <RouterLink class="back-link chat-back thread-back" to="/messages" aria-label="会话列表">
              <Icon name="arrow_back" />
            </RouterLink>
            <RouterLink class="peer-link" :to="`/members/${thread.peerId}`"
              ><span class="avatar">{{ thread.peerInitial }}</span
              ><span
                ><strong>{{ thread.peerName }}</strong
                ><PresenceBadge :status="thread.presence" :account="thread.peerId" /></span></RouterLink
            >
          </header>
          <div class="thread-snapshot">
            <img v-if="selected || thread.listing" :src="selected ? `/api/conversations/${selected}/cover` : `/api/listings/${thread.listing}/photos/0`" alt="" />
            <div><small class="subtle">会话商品快照</small><strong>{{ thread.title }}</strong><span class="price">¥{{ thread.price }}</span></div>
            <RouterLink v-if="thread.orderId" class="button" :to="`/orders/${thread.orderId}`">查看订单</RouterLink>
            <RouterLink v-else-if="thread.listingVisible || !selected" class="button" :to="`/listings/${thread.listing}`">查看商品</RouterLink>
          </div>
          <PickupMeetingCard v-if="meetingOrder" :key="meetingOrder" :order-id="meetingOrder"
            :listing-id="thread.listing" :peer-id="thread.peerId" />
          <div ref="stream" class="thread-log" aria-label="聊天记录" @scroll="closeMessageMenu">
            <button v-if="thread.hasOlder" class="button older" type="button" @click="older">
              查看更早消息
            </button>
            <template v-for="item in thread.messages || []" :key="item.sequence">
              <!-- 撤回后保留时间和提示，独立于消息气泡与长按菜单。 -->
              <div v-if="item.retracted" class="message-meta recall-meta" :class="{ own: item.own }">
                <time>{{ item.time }}</time>
                <span>{{ item.own ? '你撤回了一条消息' : '对方撤回了一条消息' }}</span>
                <button v-if="item.own && item.editUntil > clock && thread.canSend !== false"
                  class="text-action message-edit" type="button" :disabled="!!reediting" @click="editAgain(item)">重新编辑</button>
              </div>
              <div
                v-else
                class="message-bubble"
                :class="{ own: item.own }"
                @contextmenu="showMessageMenu(item, $event)" @keydown="showMessageMenu(item, $event)"
                @pointerdown="startPress(item, $event)" @pointermove="movePress"
                @pointerup="stopPress" @pointerleave="stopPress" @pointercancel="stopPress"
                @click.capture="suppressPressClick(item, $event)"
              >
                <button v-if="item.attachment" type="button" class="message-attachment" @click="viewAttachment(item)"
                  :aria-label="item.attachmentType.startsWith('image/') ? '查看聊天图片' : '播放聊天视频'">
                  <img v-if="item.attachmentType.startsWith('image/')" :src="item.attachment" alt="聊天图片" loading="lazy" />
                  <span v-else><Icon name="open_in_new" /> 播放视频</span>
                </button>
                <div v-else class="message-text" :tabindex="canRecall(item) ? 0 : undefined">{{ item.body }}</div>
                <small class="message-meta">
                  <time>{{ item.time }}</time>
                  <span v-if="item.read">· 已读</span>
                </small>
              </div>
            </template>
          </div>
          <form v-if="thread.canSend !== false" class="thread-composer" @submit.prevent="send">
            <div v-if="attachment" class="chat-upload-preview">
              <video v-if="attachment.video" :src="attachment.url" preload="metadata" controls playsinline></video>
              <img v-else :src="attachment.url" alt="待发送图片预览" />
              <span :title="attachment.file.name">{{ attachment.file.name }}</span>
              <button type="button" class="text-action" :disabled="busy" @click="clearAttachment">移除</button>
            </div>
            <div v-if="tray" class="composer-options" :class="{ 'composer-emojis': tray === 'emoji' }"
              :aria-label="tray === 'emoji' ? '常用表情' : '常用语'">
              <button v-for="entry in (tray === 'emoji' ? emojis : phrases)" :key="entry" type="button" @click="insertPhrase(entry)">{{ entry }}</button>
            </div>
            <div class="composer-tools" aria-label="编辑消息">
              <label class="button composer-attach">
                <Icon name="photo_camera" /> 图片或视频
                <input type="file" accept=".jpg,.jpeg,.png,.mp4,.webm" aria-label="添加图片或视频"
                  :disabled="busy" @change="chooseAttachment" />
              </label>
              <button class="button" type="button" :aria-pressed="tray === 'emoji'"
                @click="tray = tray === 'emoji' ? '' : 'emoji'">表情</button>
              <button class="button" type="button" :aria-pressed="tray === 'phrases'"
                @click="tray = tray === 'phrases' ? '' : 'phrases'">常用语</button>
            </div>
            <div class="thread-compose">
              <textarea ref="composer" v-model="body" maxlength="1000" rows="2" placeholder="输入消息"
                aria-label="消息内容" @keydown.enter="enterMessage"></textarea>
              <button class="button primary" type="submit" :disabled="busy || (!attachment && !body.trim())">
                {{ attachment ? '发送附件' : '发送' }}
              </button>
            </div>
          </form>
          <p v-else class="subtle">{{ thread.sendReason }}</p>
        </template>
      </section>
    </div>
  </div>
  <Teleport to="body">
    <div v-if="menuItem" ref="menuElement" class="message-context-menu" role="menu" aria-label="消息操作"
      :style="{ left: `${messageMenu.x}px`, top: `${messageMenu.y}px` }" @keydown.esc.stop.prevent="escapeMessageMenu"
      @keydown.tab="closeMessageMenu">
      <button type="button" role="menuitem" :disabled="!!retracting" @click="retract(menuItem)">撤回</button>
    </div>
  </Teleport>
  <dialog ref="attachmentDialog" class="picker chat-media-dialog" aria-labelledby="chat-media-title" @close="preview = null">
    <div class="picker-header">
      <h2 id="chat-media-title">{{ preview?.attachmentType?.startsWith('video/') ? '聊天视频' : '聊天图片' }}</h2>
      <button class="icon-button" type="button" aria-label="关闭预览" @click="attachmentDialog.close()"><Icon name="close" /></button>
    </div>
    <video v-if="preview?.attachmentType?.startsWith('video/')" :src="preview.attachment" controls playsinline preload="metadata"></video>
    <img v-else-if="preview" :src="preview.attachment" alt="聊天图片" />
  </dialog>
  <dialog ref="deleteDialog" class="picker" aria-labelledby="conversation-delete-title">
    <h2 id="conversation-delete-title">删除所选会话？</h2>
    <p>这会移除你这边目前选中的聊天记录。对方记录继续保留，新消息到达后会话会重新出现。</p>
    <p v-if="deleteError" class="notice" role="alert">{{ deleteError }}</p>
    <div class="action-row">
      <button class="button" type="button" autofocus :disabled="deleting" @click="deleteDialog.close()">取消</button>
      <button class="button primary" type="button" :disabled="deleting" @click="deleteConversations">确认删除</button>
    </div>
  </dialog>
</template>
