<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import PageNavigation from './PageNavigation.vue'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'
import { useListPagination } from './list-pagination.js'

const states = [
  ['all', '全部'], ['AVAILABLE', '在售'], ['PENDING_REVIEW', '待审核'],
  ['RESERVED', '已预订'], ['SOLD', '已售出'], ['WITHDRAWN', '已下架'],
]
const route = useRoute()
const router = useRouter()
const status = computed(() => states.some(([value]) => route.query.status === value) ? route.query.status : 'all')
const { page, pageSize, go, resize } = useListPagination()
const revision = ref(0)
const result = ref(null)
const error = ref('')
const histories = ref({})
const pending = ref(null)
const confirmDialog = ref()
const busy = ref(false)
const loading = ref(false)
const historyRequest = new AbortController()

// 商品列表由路由中的状态、页码与每页条数决定，更新请求可取消。
watch([status, page, pageSize, revision], async (_, previous, cleanup) => {
  const request = new AbortController()
  cleanup(() => request.abort())
  error.value = ''
  loading.value = true
  try {
    const params = new URLSearchParams({ status: status.value, page: page.value, pageSize: pageSize.value })
    const next = await api(`/me/listing-workspace?${params}`, { signal: request.signal })
    if (!request.signal.aborted) result.value = next
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}, { immediate: true })
onUnmounted(() => historyRequest.abort())

function chooseStatus(value) {
  router.push({ path: route.path, query: { ...route.query, page: undefined, status: value === 'all' ? undefined : value } })
}

// 展开记录时才查询单件商品的审核历史，并复用已经下载的记录。
async function readHistory(event, id) {
  if (!event.target.open || histories.value[id]) return
  try {
    histories.value[id] = await api(`/listings/${id}/history`, { signal: historyRequest.signal })
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  }
}

// 打开确认框时记下目标商品和动作，提交仍使用该商品的版本。
function reviewAction(entry, action) {
  pending.value = { entry, action }
  confirmDialog.value.showModal()
}

async function changeState() {
  if (!pending.value || busy.value) return
  const { entry, action } = pending.value
  busy.value = true
  error.value = ''
  try {
    await api(`/me/listing-workspace/${entry.product.id}/state`, { method: 'POST', body: { action, version: entry.version } })
    delete histories.value[entry.product.id]
    revision.value++
    confirmDialog.value.close()
    showFeedback(action === 'withdraw' ? '商品已撤回，可在「已下架」中修改或删除' : '商品已删除')
  } catch (failure) {
    if (failure.status === 409) revision.value++
    confirmDialog.value.close()
    showFeedback(readableError(failure), 'error')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="heading-row">
    <div><h1>我的发布</h1><p>{{ result?.counts.AVAILABLE ?? 0 }} 件在售 · {{ result?.counts.PENDING_REVIEW ?? 0 }} 件等待审核</p></div>
    <RouterLink class="button primary" to="/publish"><Icon name="add" />发布闲置</RouterLink>
  </div>
  <div class="mine-filters">
    <div class="section-tabs" aria-label="发布状态">
      <button v-for="[value, label] in states" :key="value" type="button" :aria-pressed="status === value"
        @click="chooseStatus(value)">{{ label }}<small>{{ result?.counts[value] ?? 0 }}</small></button>
    </div>
    <PageNavigation :page="result?.page ?? 1" :pages="result?.pages ?? 1" :page-size="pageSize"
      :busy="loading" @go="go" @resize="resize" />
  </div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="!result && !error" class="subtle" role="status">正在加载发布记录…</p>
  <p v-else-if="result && !result.items.length" class="empty">当前状态下暂无商品。</p>
  <div v-if="result" class="manage-list" :aria-busy="loading">
    <article v-for="entry in result.items" :key="entry.product.id" class="managed-item">
      <RouterLink class="managed-cover" :to="{ path: `/listings/${entry.product.id}`, query: { from: route.fullPath } }"
        :aria-label="`查看${entry.product.title}`">
        <img :src="entry.product.cover" alt="" loading="lazy" decoding="async" width="600" height="450" />
      </RouterLink>
      <div class="managed-copy">
        <div class="managed-title">
          <h2><RouterLink :to="{ path: `/listings/${entry.product.id}`, query: { from: route.fullPath } }">{{ entry.product.title }}</RouterLink></h2>
          <span class="status-chip">{{ entry.product.statusLabel }}</span>
        </div>
        <p class="subtle">{{ entry.product.categoryLabel }} · {{ entry.product.campus }} · {{ entry.product.published }}发布</p>
        <strong class="price">¥{{ entry.product.price }}</strong>
        <p v-if="entry.reason" class="notice">退回意见　{{ entry.reason }}</p>
        <details class="history-panel" @toggle="readHistory($event, entry.product.id)">
          <summary>发布与审核记录</summary>
          <ol v-if="histories[entry.product.id]?.length" class="history-list">
            <li v-for="(event, index) in histories[entry.product.id]" :key="index">
              <strong>{{ event.label }}</strong><small>{{ event.time }} · {{ event.actor }} · 第{{ event.version }}版</small>
              <p v-if="event.reason">{{ event.reason }}</p>
            </li>
          </ol>
          <p v-else class="subtle">{{ histories[entry.product.id] ? '暂无处理记录。' : '正在加载记录…' }}</p>
        </details>
      </div>
      <div class="management-actions">
        <RouterLink v-if="entry.orderId" class="button" :to="`/orders/${entry.orderId}`">查看订单</RouterLink>
        <RouterLink v-if="entry.product.status === 'WITHDRAWN' && entry.canResubmit" class="button primary"
          :to="`/mine/${entry.product.id}/edit`"><Icon name="edit" />修改并重新提交</RouterLink>
        <button v-if="entry.canEdit && ['AVAILABLE','PENDING_REVIEW'].includes(entry.product.status)"
          type="button" class="button" @click="reviewAction(entry, 'withdraw')">撤回商品</button>
        <button v-if="entry.canEdit && entry.product.status === 'WITHDRAWN'" type="button"
          class="button danger-action" @click="reviewAction(entry, 'delete')">删除商品</button>
      </div>
    </article>
  </div>
  <dialog ref="confirmDialog" class="picker" aria-labelledby="manage-action-title">
    <h2 id="manage-action-title">{{ pending?.action === 'delete' ? '删除这件商品？' : '撤回这件商品？' }}</h2>
    <p>{{ pending?.entry.product.title }}</p>
    <p class="subtle">{{ pending?.action === 'delete' ? '商品会从发布列表移除，已有订单和咨询记录仍可查看。' : '撤回后可修改并重新提交审核。' }}</p>
    <div class="action-row">
      <button class="button" type="button" autofocus :disabled="busy" @click="confirmDialog.close()">取消</button>
      <button class="button primary" type="button" :disabled="busy" @click="changeState">确认{{ pending?.action === 'delete' ? '删除' : '撤回' }}</button>
    </div>
  </dialog>
</template>
