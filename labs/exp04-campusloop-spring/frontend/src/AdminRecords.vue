<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import Icon from './Icon.vue'
import { api, readableError } from './api.js'
import { requestKey } from './request-key.js'

const route = useRoute()
const view = computed(() => route.meta.view)
const data = ref(null)
const page = ref(1)
const q = ref('')
const keyword = ref('')
const auditResult = ref('all')
const operationState = ref('all')
const selected = ref(0)
const error = ref('')
const note = ref('')
const busy = ref(false)
const exportForm = reactive({ kind: 'TRADES', side: 'all', state: 'all', result: 'all', keyword: '' })
const outcomes = [['all','全部结果'],['SUCCESS','成功'],['DENIED','拒绝'],['PREVIEW','已预演'],['REJECTED','已驳回']]
const stages = [['all','全部阶段'],['ongoing','进行中'],['REQUESTED','待接单'],['WAITING_HANDOVER','待交付'],
  ['WAITING_CONFIRMATION','待确认'],['COMPLETED','已完成'],['CANCELLED','已取消'],['EXPIRED','超时关闭']]
const queueStates = [['all','全部投影'],['pending','待送达'],['retry','待重试'],['delivered','已送达']]
let request
let timer
let submission

// 不同管理页的筛选条件各自独立，切页先清掉上一页的临时工作状态。
watch(view, current => {
  data.value = null
  selected.value = 0
  page.value = 1
  note.value = ''
  if (current === 'exports') {
    Object.assign(exportForm, { kind: route.query.kind === 'AUDIT' ? 'AUDIT' : 'TRADES',
      keyword: typeof route.query.q === 'string' ? route.query.q : '', result: route.query.result || 'all',
      side: 'all', state: 'all',
    })
  }
}, { immediate: true })

// 后台刷新沿用当前筛选并降低打扰，主动筛选则及时显示失败原因。
async function load(silent = false) {
  if (!['audit','operations','exports'].includes(view.value)) return
  if (silent && request) return
  request?.abort()
  const pending = new AbortController()
  request = pending
  const params = new URLSearchParams({ page: page.value })
  if (view.value === 'audit') {
    if (selected.value) params.set('id', selected.value)
    else {
      params.set('q', keyword.value)
      params.set('result', auditResult.value)
    }
  }
  if (view.value === 'operations') {
    params.set('state', operationState.value)
    if (selected.value) params.set('run', selected.value)
  }
  if (view.value === 'exports' && selected.value) params.set('id', selected.value)
  try {
    const result = await api('/work/admin/' + view.value + '?' + params, { signal: pending.signal })
    if (pending === request) data.value = result
  } catch (failure) {
    if (!silent && failure.name !== 'AbortError') error.value = readableError(failure)
  } finally {
    if (pending === request) request = undefined
  }
}
watch([view, page, keyword, auditResult, operationState, selected], () => {
  error.value = ''
  load()
}, { immediate: true })
onMounted(() => {
  timer = setInterval(() => {
    if (view.value === 'exports' && !document.hidden && data.value?.items.some(item => !item.terminal)) load(true)
  }, 2500)
})
onUnmounted(() => { clearInterval(timer); request?.abort() })

async function run(action) {
  if (busy.value) return
  busy.value = true
  note.value = error.value = ''
  try {
    await action()
    await load()
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}
function operate(action, event = 0) {
  return run(async () => {
    const response = await api('/work/admin/operations', { method: 'POST', body: { action, event } })
    if (response.run) selected.value = response.run
    note.value = action === 'check' ? '本次一致性检查已保存。' : action === 'replay' ? '已重放原通知事件。' : '已执行一次运行维护。'
  })
}
// 导出请求带当前筛选条件与提交键，便于服务端复用同一创建结果。
function createExport() {
  return run(async () => {
    const payload = JSON.stringify(exportForm)
    if (submission?.payload !== payload) submission = { payload, key: requestKey() }
    const response = await api('/work/admin/exports', { method: 'POST', body: { ...exportForm, key: submission.key } })
    submission = null
    selected.value = response.id
    page.value = 1
    note.value = '导出任务已受理。'
  })
}
function cancel(id) {
  return run(async () => {
    await api('/work/admin/exports/' + id + '/cancel', { method: 'POST' })
    note.value = '取消请求已受理。'
  })
}
</script>

<template>
  <div class="heading-row"><h1>{{ route.meta.title }}</h1></div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="note" class="success-note" role="status">{{ note }}</p>
  <p v-if="!data && !error" class="subtle" role="status">正在加载…</p>
  <template v-if="data">
    <template v-if="view === 'audit'">
      <form class="preference-controls" @submit.prevent="keyword = q.trim(); selected = 0; page = 1">
        <label>搜索审计<input v-model="q" type="search" maxlength="80" placeholder="操作者、动作或摘要" /></label>
        <label>处理结果<select v-model="auditResult" @change="selected = 0; page = 1">
          <option v-for="[value,label] in outcomes" :key="value" :value="value">{{ label }}</option>
        </select></label>
        <button class="button" type="submit">筛选</button>
        <RouterLink class="button" :to="{path:'/exports',query:{kind:'AUDIT',q:keyword,result:auditResult}}"><Icon name="download" />导出审计</RouterLink>
      </form>
      <section class="form-card admin-table">
        <div class="results-head"><h2>{{ selected ? '审计详情' : '审计列表' }}</h2>
          <button v-if="selected" class="button" @click="selected = 0">返回列表</button>
          <span v-else class="subtle">{{ data.total }} 条</span>
        </div>
        <p v-if="!data.items.length" class="empty">暂无符合条件的审计记录。</p>
        <table v-else><thead><tr><th>时间 / 操作者</th><th>动作 / 摘要</th><th>目标</th><th>结果</th><th>策略</th></tr></thead>
          <tbody><tr v-for="item in data.items" :key="item.id">
            <td>{{ item.time }}<small>{{ item.actor }}</small></td>
            <td><button class="text-action" @click="selected = item.id">{{ item.action }}</button><small>{{ item.summary }}</small></td>
            <td>{{ item.target }}</td><td>{{ outcomes.find(([code]) => code === item.result)?.[1] || item.result }}</td><td>v{{ item.revision }}</td>
          </tr></tbody>
        </table>
        <div v-if="selected && data.items[0]?.evidence" class="admin-evidence">
          <h3>审计证据</h3><pre>{{ data.items[0].evidence }}</pre>
        </div>
      </section>
    </template>
    <template v-if="view === 'operations'">
      <div class="preview-metrics">
        <span><strong>{{ data.pending }}</strong>待送达投影</span><span><strong>{{ data.retry }}</strong>等待重试</span>
        <span><strong>{{ data.overdue }}</strong>到期预订待回收</span><span><strong>{{ data.delivered }}</strong>已送达投影</span>
      </div>
      <section class="form-card settings-line">
        <div><h2>{{ data.running ? '维护器运行中' : '维护器已停止' }}</h2>
          <p v-if="data.pulse" class="subtle">最近一轮 {{ data.pulse.time }} · 关闭 {{ data.pulse.expired }} 笔 · 派生 {{ data.pulse.delivered }} 项</p>
          <p v-if="data.pulse?.error" class="notice">{{ data.pulse.error }}</p></div>
        <div class="management-actions">
          <button class="button" type="button" :disabled="busy" @click="operate('maintain')">执行运行维护</button>
          <button class="button primary" type="button" :disabled="busy" @click="operate('check')">执行一致性检查</button>
        </div>
      </section>
      <section class="form-card admin-table">
        <div class="results-head"><h2>通知投影</h2><label>投影状态
          <select v-model="operationState" @change="page = 1">
            <option v-for="[value,label] in queueStates" :key="value" :value="value">{{ label }}</option>
          </select></label></div>
        <p v-if="!data.deliveries.length" class="empty">暂无符合条件的投影记录。</p>
        <table v-else><thead><tr><th>事件</th><th>来源</th><th>状态</th><th>收件人 / 尝试</th><th>操作</th></tr></thead>
          <tbody><tr v-for="item in data.deliveries" :key="item.id + item.observer">
            <td><strong>{{ item.title }}</strong><details><summary>查看通知内容</summary><p>{{ item.body }}</p></details></td>
            <td>{{ item.source }}<small>{{ item.observer }}</small></td>
            <td>{{ queueStates.find(([code]) => code === item.state)?.[1] }}<small>{{ item.time }}{{ item.error ? ' · ' + item.error : '' }}</small></td>
            <td>{{ item.recipients }} 人 / {{ item.attempts }} 次</td>
            <td><button class="text-action" :disabled="busy" @click="operate('replay', item.id)">重放</button></td>
          </tr></tbody>
        </table>
      </section>
      <section class="form-card settings-card">
        <div class="results-head"><h2>一致性检查记录</h2><label v-if="data.history.length">检查批次
          <select :value="selected || data.check?.id" @change="selected = Number($event.target.value)">
            <option v-for="entry in data.history" :key="entry.id" :value="entry.id">#{{ entry.id }} · {{ entry.time }}</option>
          </select></label></div>
        <p v-if="!data.check" class="subtle">开始检查后可查看逐项结果。</p>
        <template v-else>
          <p>{{ data.check.total }} 项 · {{ data.check.errors }} 项错误 · {{ data.check.warnings }} 项警告</p>
          <details v-for="group in data.check.groups" :key="group.label" class="history-panel">
            <summary>{{ group.label }}</summary>
            <ul class="history-list"><li v-for="finding in group.findings" :key="finding.code">
              <strong>{{ finding.label }}</strong><small>{{ finding.severity }} · 涉及 {{ finding.affected }} 条</small>
              <p>{{ finding.explanation }}</p><p v-if="finding.samples">{{ finding.samples }}</p>
            </li></ul>
          </details>
        </template>
      </section>
    </template>
    <template v-if="view === 'exports'">
      <form class="form-card settings-card" @submit.prevent="createExport">
        <h2>新建导出任务</h2>
        <fieldset class="export-fields" :disabled="busy || !data.kinds.length">
          <label class="field">报表类型<select v-model="exportForm.kind">
            <option v-for="kind in data.kinds" :key="kind.code" :value="kind.code">{{ kind.label }}</option>
          </select></label>
          <template v-if="exportForm.kind === 'TRADES'">
            <label class="field">交易方向<select v-model="exportForm.side"><option value="all">可查阅的全部</option><option value="buying">我买入的</option><option value="selling">我卖出的</option></select></label>
            <label class="field">交易阶段<select v-model="exportForm.state"><option v-for="[value,label] in stages" :key="value" :value="value">{{ label }}</option></select></label>
          </template>
          <label v-else class="field">处理结果<select v-model="exportForm.result"><option v-for="[value,label] in outcomes" :key="value" :value="value">{{ label }}</option></select></label>
          <label class="field">关键词<input v-model.trim="exportForm.keyword" maxlength="80" /></label>
        </fieldset>
        <button class="button primary" type="submit" :disabled="busy || !data.kinds.some(item => item.code === exportForm.kind)">
          <Icon name="download" />创建导出
        </button>
        <p class="subtle">任务容量占用 {{ data.occupied }} / 10 · {{ data.running ? '工作线程运行中' : '工作线程已停止' }}</p>
      </form>
      <section v-if="data.selected" class="form-card settings-card export-detail">
        <div class="results-head"><h2>#{{ data.selected.id }} {{ data.selected.label }}</h2><span class="status-chip">{{ data.selected.statusLabel }}</span></div>
        <progress :value="data.selected.percent" max="100" aria-label="导出进度"></progress>
        <p>{{ data.selected.rows }} / {{ data.selected.totalRows }} 行 · {{ data.selected.scope }}</p>
        <p class="subtle">身份 {{ data.selected.roles }} · 策略 v{{ data.selected.revision }} / {{ data.selected.publishedRevisionLabel }}</p>
        <p v-if="data.selected.message">{{ data.selected.message }}</p>
        <p v-if="data.selected.sha256">SHA-256 <code>{{ data.selected.sha256 }}</code></p>
        <div class="action-row">
          <button v-if="data.selected.cancellable" class="button" type="button" :disabled="busy" @click="cancel(data.selected.id)">取消任务</button>
          <a v-if="data.selected.downloadable" class="button primary" :href="'/api/work/admin/exports/' + data.selected.id + '/download'"><Icon name="download" />下载 CSV</a>
        </div>
        <p v-if="data.selected.downloadReason" class="subtle">{{ data.selected.downloadReason }}</p>
      </section>
      <section class="form-card admin-table">
        <h2>导出历史</h2>
        <p v-if="!data.items.length" class="empty">暂无导出任务。</p>
        <table v-else><thead><tr><th>任务</th><th>提交时间</th><th>进度</th><th>状态</th></tr></thead>
          <tbody><tr v-for="item in data.items" :key="item.id">
            <td><button class="text-action" @click="selected = item.id">#{{ item.id }} {{ item.label }}</button></td>
            <td>{{ item.created }}</td><td>{{ item.rows }} / {{ item.totalRows }} 行</td><td>{{ item.statusLabel }}</td>
          </tr></tbody>
        </table>
      </section>
    </template>
    <div v-if="data.pages > 1" class="paging">
      <button class="button" :disabled="data.page <= 1" @click="page = data.page - 1">上一页</button>
      <span>{{ data.page }} / {{ data.pages }}</span>
      <button class="button" :disabled="data.page >= data.pages" @click="page = data.page + 1">下一页</button>
    </div>
  </template>
</template>

