<script setup>
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import Icon from './Icon.vue'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'

const props = defineProps({ summary: Object })
const emit = defineEmits(['changed'])
const router = useRouter()
const categories = [
  ['all', '全部通知'],
  ['trade', '交易进展'],
  ['listing', '发布与审核'],
  ['system', '系统通知'],
]
const kind = ref('all')
const unread = ref(false)
const page = ref(1)
const revision = ref(0)
const result = ref(null)
const error = ref('')
const busy = ref(false)
// 全部通知的第一页可直接复用消息侧栏已有摘要。
const firstPage = computed(() => kind.value === 'all' && !unread.value && page.value === 1)
watch([firstPage, kind, unread, page, revision], async (_, previous, cleanup) => {
  result.value = null
  error.value = ''
  if (firstPage.value) return
  const request = new AbortController()
  cleanup(() => request.abort())
  const params = new URLSearchParams({ kind: kind.value, unread: unread.value, page: page.value })
  try {
    result.value = await api(`/me/notifications?${params}`, { signal: request.signal })
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  }
}, { immediate: true })
const shown = computed(() => firstPage.value ? props.summary : result.value)

// 逐条阅读和全部标记已读都会同步侧栏和底部导航的未读状态。
async function read(item) {
  if (busy.value) return
  const linked = item?.orderId ? `/orders/${item.orderId}` :
    item?.listingId && !item.listingDeleted ? `/listings/${item.listingId}` : null
  busy.value = true
  error.value = ''
  try {
    if (!item || !item.read) {
      await api(item ? `/me/notifications/${item.id}/read` : '/me/notifications/read-all', { method: 'POST' })
      emit('changed')
      revision.value++
      if (!item) showFeedback('全部通知已标为已读')
    }
    if (linked) await router.push(linked)
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <header class="thread-top">
    <h2>通知</h2>
    <button v-if="summary?.unreadTotal" class="button" type="button" :disabled="busy" @click="read()">
      <Icon name="done_all" />全部标记已读
    </button>
  </header>
  <div class="notice-filters chips" aria-label="通知类型">
    <button v-for="[value, label] in categories" :key="value" type="button"
      :aria-pressed="value === kind" @click="kind = value; page = 1">{{ label }}</button>
  </div>
  <label class="unread-switch"><input v-model="unread" type="checkbox" @change="page = 1" />只看未读</label>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="!shown && !error" class="subtle" role="status">正在加载通知…</p>
  <div v-if="shown" class="inbox notice-inbox">
    <p v-if="!shown.messages.length" class="empty">{{ unread ? '未读通知已看完。' : '这里暂时没有通知。' }}</p>
    <article v-for="item in shown.messages" :key="item.id" class="notice-card" :class="{ unread: !item.read }">
      <span class="notification-icon"><Icon name="notifications" /></span>
      <div><h3>{{ item.title }}</h3><p>{{ item.body }}</p><p class="subtle">{{ item.time }}</p></div>
      <button v-if="!item.read || item.orderId || (item.listingId && !item.listingDeleted)" class="button"
        type="button" :disabled="busy" @click="read(item)">
        {{ item.orderId ? '查看订单' : item.listingId && !item.listingDeleted ? '查看商品' : '标为已读' }}
      </button>
    </article>
  </div>
  <div v-if="shown?.pages > 1" class="paging">
    <button class="button" :disabled="shown.page <= 1" @click="page = shown.page - 1">上一页</button>
    <span>{{ shown.page }} / {{ shown.pages }}</span>
    <button class="button" :disabled="shown.page >= shown.pages" @click="page = shown.page + 1">下一页</button>
  </div>
</template>
