<script setup>
import { computed, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import PageNavigation from './PageNavigation.vue'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'
import { useLiveUpdates } from './live-updates.js'
import { useListPagination } from './list-pagination.js'

const filters = [
  ['personal', '全部'], ['buying', '我买到的'], ['selling', '我卖出的'],
]
const stages = [
  ['all', '全部阶段'], ['ongoing', '进行中'], ['REQUESTED', '待接单'], ['WAITING_HANDOVER', '待交付'],
  ['WAITING_CONFIRMATION', '待确认'], ['COMPLETED', '已完成'], ['CANCELLED', '已取消'], ['EXPIRED', '超时关闭'],
]
const route = useRoute()
const router = useRouter()
const { page, pageSize, go, resize } = useListPagination()
const side = computed(() => filters.some(([key]) => key === route.query.side) ? route.query.side : 'personal')
const status = computed(() => stages.some(([key]) => key === route.query.status) ? route.query.status : 'all')
const applied = computed(() => typeof route.query.q === 'string' ? route.query.q : '')
const query = ref(applied.value)
watch(applied, value => { query.value = value })
const data = ref(null)
const error = ref('')
const paging = ref(false)
const refresh = ref(0)
let loadedQuery = ''
const exporting = ref(false)
const saving = ref(false)
const exportError = ref('')
// 批选范围适用于所有匹配页，changes 只保存手动勾选或取消的例外。
const scope = ref('none')
const changes = ref(new Map())
const presets = computed(() => [
  ['all', '全选'], ['none', '取消全选'],
  ...(side.value === 'personal' ? [['buying', '勾选我买到的'], ['selling', '勾选我卖出的']] : []),
])
// 按当前账号与订单参与方关系判定这笔选中项属于买入还是卖出。
function byScope(buyer) {
  return scope.value === 'all' || scope.value === (buyer ? 'buying' : 'selling')
}
function checked(item) {
  return changes.value.get(item.id)?.checked ?? byScope(item.buyer)
}
// 以全选范围的总量为底，再用逐笔增减修正跨页选中的数量。
const selectedCount = computed(() => {
  if (!data.value) return 0
  const starting = { all: data.value.total, buying: data.value.buyingTotal, selling: data.value.sellingTotal, none: 0 }
  return Math.max(0, [...changes.value.values()].reduce((count, item) =>
    count + (item.checked ? 1 : -1), starting[scope.value]))
})

function chooseExport(value) {
  scope.value = value
  changes.value.clear()
  exportError.value = ''
}
function toggleOrder(item, enabled) {
  if (enabled === byScope(item.buyer)) changes.value.delete(item.id)
  else changes.value.set(item.id, { checked: enabled })
  exportError.value = ''
}
// 导出参数包含筛选范围和勾选差异，由服务端重新核对可读取的订单。
async function download() {
  if (!selectedCount.value || saving.value) return
  saving.value = true
  exportError.value = ''
  try {
    const included = [], excluded = []
    for (const [id, item] of changes.value) (item.checked ? included : excluded).push(id)
    const file = await api('/orders/export', { method: 'POST', csv: true, body: {
      side: side.value, status: status.value, q: applied.value, selection: scope.value, included, excluded,
    } })
    // 让浏览器从服务端已生成的文件下载，同一份结果不需要在页面再次拼 CSV。
    const url = URL.createObjectURL(file)
    const link = document.createElement('a')
    link.href = url
    link.download = 'CampusLoop-我的交易.csv'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 3000)
    showFeedback('已生成交易记录 CSV')
  } catch (failure) {
    exportError.value = readableError(failure)
  } finally {
    saving.value = false
  }
}
// 翻页和调整每页条数保留勾选，筛选范围变化时重新选择。
watch([side, status, applied], () => chooseExport('none'))
useLiveUpdates(kinds => {
  if (kinds.has('sync') || kinds.has('order')) refresh.value++
})
function filterBy(values) {
  router.push({ path: route.path, query: { ...route.query, ...values, page: undefined } })
}
watch(
  [side, page, pageSize, status, applied, refresh],
  async ([filter, current, size, stage, keyword], previous, onCleanup) => {
    const request = new AbortController()
    onCleanup(() => request.abort())
    error.value = ''
    const params = new URLSearchParams({ side: filter, page: current, pageSize: size, status: stage, q: keyword }).toString()
    paging.value = params !== loadedQuery
    try {
      const result = await api(`/orders?${params}`, { signal: request.signal })
      if (!request.signal.aborted) {
        data.value = result
        loadedQuery = params
      }
    } catch (failure) {
      if (failure.name !== 'AbortError') error.value = readableError(failure)
    } finally {
      if (!request.signal.aborted) paging.value = false
    }
  },
  { immediate: true },
)
</script>

<template>
  <div class="heading-row">
    <h1>我的交易</h1>
    <button class="button" type="button" :aria-expanded="exporting" :disabled="paging || saving || (!exporting && !data?.total)"
      @click="exporting = !exporting; chooseExport('none')">
      <Icon :name="exporting ? 'close' : 'download'" />{{ exporting ? '退出勾选' : '导出交易' }}
    </button>
  </div>
  <div class="chips" aria-label="交易筛选">
    <button
      v-for="[value, label] in filters"
      :key="value"
      type="button"
      :aria-pressed="side === value"
      @click="filterBy({ side: value === 'personal' ? undefined : value })"
    >
      {{ label }}
    </button>
  </div>
  <section v-if="exporting" class="order-export" aria-label="勾选要导出的交易">
    <div class="order-export-tools">
      <div class="chips" aria-label="批量勾选">
        <button v-for="[value, label] in presets" :key="value" type="button" :disabled="paging || saving || !data?.total"
          @click="chooseExport(value)">{{ label }}</button>
      </div>
      <div class="order-export-submit">
        <span class="subtle" aria-live="polite">已选 {{ selectedCount }} 笔</span>
        <button type="button" class="button primary" :disabled="paging || saving || !selectedCount" @click="download">
          {{ saving ? '正在导出…' : '下载 CSV' }}
        </button>
      </div>
    </div>
    <p class="subtle">勾选范围包括当前筛选结果的所有页。</p>
    <p v-if="exportError" class="notice" role="alert">{{ exportError }}</p>
  </section>
  <div class="preference-controls order-filters">
    <label>交易阶段
      <select :value="status" @change="filterBy({ status: $event.target.value === 'all' ? undefined : $event.target.value })">
        <option v-for="[value, label] in stages" :key="value" :value="value">{{ label }}</option>
      </select>
    </label>
    <form class="filter-inline" @submit.prevent="filterBy({ q: query.trim() || undefined })">
      <label>商品名称<input v-model="query" type="search" maxlength="80" placeholder="搜索我的订单" /></label>
      <button class="button" type="submit">筛选</button>
      <button v-if="applied" class="text-action" type="button" @click="filterBy({ q: undefined })">清除</button>
    </form>
    <span v-if="data" class="subtle">共 {{ data.total }} 笔交易</span>
    <PageNavigation :page="data?.page ?? 1" :pages="data?.pages ?? 1" :page-size="pageSize"
      :busy="paging" @go="go" @resize="resize" />
  </div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-else-if="!data" class="list-loading" role="status">正在加载…</p>
  <div v-else class="trade-list" :aria-busy="paging">
    <p v-if="!data.items.length" class="empty">暂无交易记录。</p>
    <component :is="exporting ? 'label' : RouterLink" v-for="item in data.items" :key="item.id"
      v-bind="exporting ? {} : { to: { path: `/orders/${item.id}`, query: { from: route.fullPath } } }"
      class="trade-row" :class="{ 'trade-row-selecting': exporting, 'trade-row-selected': exporting && checked(item) }">
      <input v-if="exporting" class="trade-select" type="checkbox" :aria-label="`选择${item.title}（${item.number}）`"
        :checked="checked(item)" :disabled="paging || saving" @change="toggleOrder(item, $event.target.checked)" />
      <span class="trade-cover" aria-hidden="true">
        <Icon name="inventory_2" />
        <img v-if="item.cover" :key="item.cover" :src="item.cover" alt="" width="60" height="60" loading="lazy"
          decoding="async" @error="$event.currentTarget.hidden = true" />
      </span>
      <span class="trade-content">
        <strong>{{ item.title }}</strong>
        <small>{{ item.buyer ? '买入' : '卖出' }} · {{ item.deliveryLabel }} · {{ item.created }}</small>
      </span>
      <span class="trade-summary"><span class="status-chip">{{ item.statusLabel }}</span><strong class="price">¥ {{ item.price }}</strong></span>
      <Icon v-if="!exporting" name="chevron_right" />
    </component>
  </div>
</template>
