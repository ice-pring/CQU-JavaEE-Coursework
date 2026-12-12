<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'
import Icon from './Icon.vue'
import { api, readableError } from './api.js'
import { useLiveUpdates } from './live-updates.js'

const props = defineProps({
  orderId: { type: Number, required: true },
  listingId: Number,
  peerId: Number,
})
const view = ref(null)
const busy = ref(false)
const error = ref('')
const dialog = ref()
const starts = ref('')
const place = ref('')
let draftVersion = 0
let request
let disposed = false
const meeting = computed(() => view.value?.meeting)
const campusTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit',
  hourCycle: 'h23',
})
const formattedTime = computed(() => meeting.value ? campusTime.format(new Date(meeting.value.startsAt)) : '')
const status = computed(() => {
  if (!meeting.value) return ''
  if (!view.value.open) return meeting.value.confirmed ? '已结束 · 曾确认' : '已结束'
  if (meeting.value.confirmed) return '已确认'
  if (Date.parse(meeting.value.startsAt) <= Date.now()) return '预约已过时'
  return meeting.value.own ? '等待对方确认' : '待你确认'
})

async function load() {
  if (disposed || busy.value || !props.orderId) return
  request?.abort()
  const pending = new AbortController()
  request = pending
  try {
    const data = await api(`/orders/${props.orderId}/meeting`, { signal: pending.signal })
    if (pending !== request) return
    // 只有同一件商品、同一个聊天对象的订单才显示在当前会话。
    const sameListing = !props.listingId || props.listingId === data.listingId
    const samePeer = !props.peerId || props.peerId === data.peerId
    view.value = sameListing && samePeer ? data : null
    if (!view.value?.canPropose && dialog.value?.open) dialog.value.close()
  } catch (failure) {
    if (pending === request && failure.status === 404) view.value = null
  }
}

watch(() => [props.orderId, props.listingId, props.peerId], () => {
  request?.abort()
  view.value = null
  error.value = ''
  dialog.value?.close()
  load()
}, { immediate: true })

useLiveUpdates(kinds => {
  if (!document.hidden && (kinds.has('sync') || kinds.has('order'))) load()
})
const timer = setInterval(() => { if (!document.hidden) load() }, 15000)
onUnmounted(() => {
  disposed = true
  clearInterval(timer)
  request?.abort()
})

function edit() {
  starts.value = ''
  place.value = meeting.value?.place || view.value.suggestedPlace
  // 实时推送可以更新卡片，表单仍按打开时所见方案提交。
  draftVersion = meeting.value?.version ?? 0
  error.value = ''
  dialog.value.showModal()
}

async function send(action) {
  if (busy.value) return
  const id = props.orderId
  request?.abort()
  busy.value = true
  error.value = ''
  try {
    // 时间框填写北京时间，提交为带时区的时间点，其他设备按同一校园时区显示。
    const body = action === 'propose'
      ? { action, version: draftVersion, startsAt: new Date(`${starts.value}:00+08:00`).toISOString(), place: place.value.trim() }
      : { action, version: meeting.value.version }
    const data = await api(`/orders/${id}/meeting`, { method: 'POST', body })
    if (id === props.orderId) {
      view.value = data
      if (dialog.value?.open) dialog.value.close()
    }
  } catch (failure) {
    if (id !== props.orderId) return
    error.value = readableError(failure)
    if (failure.status === 409 && dialog.value?.open) dialog.value.close()
  } finally {
    busy.value = false
    load()
  }
}
</script>

<template>
  <section v-if="view?.canPropose || meeting" class="pickup-meeting" aria-label="自提预约">
    <div class="pickup-meeting-copy">
      <div class="pickup-meeting-title"><Icon name="handshake" /><strong>自提预约</strong>
        <span v-if="status" class="status-chip" aria-live="polite">{{ status }}</span>
      </div>
      <p v-if="meeting"><time :datetime="meeting.startsAt">{{ formattedTime }}</time><span> · {{ meeting.place }}</span></p>
      <p v-else class="subtle">约好时间和地点，见面时再核验交接码。</p>
    </div>
    <div v-if="view.canPropose" class="pickup-meeting-actions">
      <button v-if="view.canConfirm" type="button" class="button primary" :disabled="busy" @click="send('confirm')">确认预约</button>
      <button type="button" class="button" :disabled="busy" @click="edit">{{ meeting ? '提出改约' : '提出预约' }}</button>
    </div>
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
  </section>
  <dialog ref="dialog" class="picker pickup-meeting-dialog" aria-label="安排自提预约">
    <div class="picker-header">
      <h2>{{ meeting ? '提出改约' : '提出自提预约' }}</h2>
      <button type="button" class="icon-button" aria-label="关闭预约" @click="dialog.close()"><Icon name="close" /></button>
    </div>
    <form @submit.prevent="send('propose')">
      <label class="field">见面时间（北京时间）<input v-model="starts" type="datetime-local" required /></label>
      <label class="field">见面地点<input v-model="place" autocomplete="off" maxlength="80" required /></label>
      <p v-if="error" class="notice" role="alert">{{ error }}</p>
      <div class="action-row">
        <button type="button" class="button" @click="dialog.close()">取消</button>
        <button type="submit" class="button primary" :disabled="busy || !starts || !place.trim()">发给对方确认</button>
      </div>
    </form>
  </dialog>
</template>
