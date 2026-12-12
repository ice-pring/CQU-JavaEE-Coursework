<script setup>
import { computed, reactive, ref, watch } from 'vue'
import Icon from './Icon.vue'
import { api, readableError } from './api.js'
import { campuses } from './catalog-options.js'

const role = ref('REVIEWER')
const user = ref(0)
const page = ref(1)
const revision = ref(0)
const data = ref(null)
const preview = ref(null)
const error = ref('')
const note = ref('')
const busy = ref(false)
const policy = reactive({ label: '', enabled: true, parents: [], mutexes: [], grants: [] })
const membership = reactive({ roles: [], campuses: [] })
const condition = reactive({ operation: 'freeze', reason: '' })
const snapshotName = ref('')
const selected = computed(() => data.value?.selectedUser)
const otherRoles = computed(() => (data.value?.roles ?? []).filter(item => item.code !== role.value))
const scopes = [['OWN','本人相关'],['CAMPUS','被管理校区'],['ITEM','指定商品'],['ALL','全部目标']]
const accountOps = [['freeze','冻结交易'],['unfreeze','恢复交易'],['disable','停用账号'],['enable','启用账号']]
let grantKey = 0

// 切换角色或成员时重新生成表单内容，清掉上一份预演，避免误提交。
watch([role, user, page, revision], async (_, previous, cleanup) => {
  const request = new AbortController()
  cleanup(() => request.abort())
  error.value = ''
  try {
    const params = new URLSearchParams({ role: role.value, user: user.value, page: page.value })
    const view = await api('/work/admin/governance?' + params, { signal: request.signal })
    if (request.signal.aborted) return
    data.value = view
    if (!previous?.length || role.value !== previous[0] || revision.value !== previous[3]) {
      Object.assign(policy, { label: view.selectedRole.label, enabled: view.selectedRole.enabled,
        parents: view.parents, mutexes: view.mutexes,
        grants: view.grants.map(g => ({ key: ++grantKey, permission: g.permissionCode, scope: g.scope, reference: g.reference })),
      })
    }
    if (!previous?.length || user.value !== previous[1] || revision.value !== previous[3]) {
      Object.assign(membership, { roles: view.userRoles ?? [], campuses: view.userCampuses ?? [] })
      Object.assign(condition, { operation: selected.value?.frozen ? 'unfreeze' : 'freeze', reason: '' })
    }
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  }
}, { immediate: true })

async function run(operation) {
  if (busy.value) return
  busy.value = true
  note.value = error.value = ''
  try {
    await operation()
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}

function addGrant() {
  policy.grants.push({ key: ++grantKey, permission: data.value.permissions[0].code, scope: 'ALL', reference: '' })
}

// 提交前保存版本和暂拟变更，由服务端计算影响范围并签发确认凭据。
function requestPreview(action, params) {
  return run(async () => {
    preview.value = await api('/work/admin/governance/preview', {
      method: 'POST', body: { action, revision: data.value.revision, ...params },
    })
  })
}
function previewRole() {
  const grants = policy.grants.map(g => ({ permission: g.permission, scope: g.scope, reference: g.scope === 'ITEM' ? g.reference : '' }))
  return requestPreview('role', { ...policy, role: role.value, grants })
}
// 确认时提交服务端签发的凭据，角色、权限和范围沿用刚才预演的方案。
function submitPreview() {
  return run(async () => {
    const applied = await api('/work/admin/governance/commit', { method: 'POST', body: { token: preview.value.token } })
    preview.value = null
    note.value = '策略已更新至 v' + applied.revision + '。'
    revision.value++
  })
}
function saveSnapshot() {
  return run(async () => {
    await api('/work/admin/governance/snapshot', { method: 'POST', body: { role: role.value, label: snapshotName.value.trim() } })
    snapshotName.value = ''
    note.value = '角色快照已保存。'
    revision.value++
  })
}
</script>

<template>
  <div class="heading-row"><div><h1>账号与权限</h1><p v-if="data">策略 v{{ data.revision }} · {{ data.roleCount }} 类身份 · {{ data.userCount }} 个账号</p></div></div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="note" class="success-note" role="status">{{ note }}</p>
  <p v-if="!data && !error" class="subtle" role="status">正在读取权限配置…</p>
  <template v-if="data">
    <section v-if="preview" class="form-card governance-preview" aria-label="权限变更预演">
      <div class="results-head"><h2>变更预演</h2><span class="status-chip">版本 v{{ preview.revision }}</span></div>
      <p>{{ preview.summary }} · {{ preview.expiresLabel }}前可提交</p>
      <div class="preview-metrics">
        <span><strong>{{ preview.affectedUsers }}</strong>受影响账号</span>
        <span><strong>{{ preview.gained }}</strong>新增允许</span>
        <span><strong>{{ preview.lost }}</strong>撤销允许</span>
        <span><strong>{{ preview.changedListings }}</strong>联动商品</span>
      </div>
      <ul v-if="preview.examples?.length" class="history-list">
        <li v-for="(item,index) in preview.examples" :key="index">
          {{ item.userName }} · {{ item.permissionLabel }} · {{ item.target }}
          <strong>{{ item.before ? '允许' : '拒绝' }} → {{ item.after ? '允许' : '拒绝' }}</strong>
        </li>
      </ul>
      <div class="action-row">
        <button class="button" type="button" @click="preview = null">放弃本次预演</button>
        <button class="button primary" type="button" :disabled="busy" @click="submitPreview">确认并提交变更</button>
      </div>
    </section>
    <div v-else class="governance-layout">
      <section class="form-card settings-card">
        <h2>角色授权</h2>
        <form @submit.prevent="previewRole">
          <div class="form-grid">
            <label class="field">角色<select v-model="role"><option v-for="item in data.roles" :key="item.code" :value="item.code">{{ item.label }}</option></select></label>
            <label class="field">显示名称<input v-model.trim="policy.label" required maxlength="48" /></label>
          </div>
          <label class="unread-switch"><input v-model="policy.enabled" type="checkbox" />启用角色</label>
          <div class="form-grid">
            <fieldset class="inline-options"><legend>继承角色</legend>
              <label v-for="item in otherRoles" :key="item.code"><input v-model="policy.parents" type="checkbox" :value="item.code" />{{ item.label }}</label>
            </fieldset>
            <fieldset class="inline-options"><legend>互斥角色</legend>
              <label v-for="item in otherRoles" :key="item.code"><input v-model="policy.mutexes" type="checkbox" :value="item.code" />{{ item.label }}</label>
            </fieldset>
          </div>
          <div class="results-head"><h3>权限条目</h3><button class="button" type="button" @click="addGrant">新增授权</button></div>
          <div v-for="(grant,index) in policy.grants" :key="grant.key" class="grant-row">
            <select v-model="grant.permission" :aria-label="'授权项目 ' + (index + 1)" required>
              <option v-for="item in data.permissions" :key="item.code" :value="item.code">{{ item.label }}</option>
            </select>
            <select v-model="grant.scope" :aria-label="'授权范围 ' + (index + 1)" required>
              <option v-for="[value,label] in scopes" :key="value" :value="value">{{ label }}</option>
            </select>
            <input v-if="grant.scope === 'ITEM'" v-model.trim="grant.reference" required inputmode="numeric" maxlength="18" placeholder="商品编号" aria-label="指定商品编号" />
            <button type="button" class="icon-button danger-action" :aria-label="'移除授权 ' + (index + 1)" @click="policy.grants.splice(index,1)"><Icon name="close" /></button>
          </div>
          <button class="button primary" type="submit" :disabled="busy">预演角色变更</button>
        </form>
        <details class="history-panel">
          <summary>角色快照</summary>
          <form class="filter-inline" @submit.prevent="saveSnapshot">
            <label>快照名称<input v-model.trim="snapshotName" required maxlength="80" /></label>
            <button type="submit" class="button" :disabled="busy">保存当前策略</button>
          </form>
          <ul class="history-list">
            <li v-for="item in data.snapshots" :key="item.id">
              <strong>{{ item.label }}</strong><small>{{ item.time }} · v{{ item.revision }}</small>
              <button class="text-action" type="button" :disabled="busy" @click="requestPreview('restore', { snapshot: item.id })">预演恢复</button>
            </li>
          </ul>
        </details>
      </section>
      <section class="form-card settings-card">
        <h2>账号成员与状态</h2>
        <label class="field">选择账号<select v-model.number="user"><option :value="0">请选择</option>
          <option v-for="entry in data.users" :key="entry.account.id" :value="entry.account.id">{{ entry.account.name }} · {{ entry.account.username }}</option>
        </select></label>
        <div v-if="data.pages > 1" class="paging">
          <button class="button" :disabled="data.page <= 1" @click="page = data.page - 1; user = 0">上一页</button>
          <span>{{ data.page }} / {{ data.pages }}</span>
          <button class="button" :disabled="data.page >= data.pages" @click="page = data.page + 1; user = 0">下一页</button>
        </div>
        <template v-if="selected">
          <p class="subtle">{{ selected.campus }} · {{ selected.enabled ? '启用' : '已停用' }}{{ selected.frozen ? ' · 交易冻结' : '' }}</p>
          <form @submit.prevent="requestPreview('membership', { user, ...membership })">
            <fieldset class="inline-options"><legend>角色成员关系</legend>
              <label v-for="item in data.roles.filter(role => role.code === selected.kind)" :key="item.code">
                <input v-model="membership.roles" type="checkbox" :value="item.code" />{{ item.label }}
              </label>
            </fieldset>
            <fieldset class="inline-options"><legend>管理校区</legend>
              <label v-for="campus in campuses" :key="campus"><input v-model="membership.campuses" type="checkbox" :value="campus" />{{ campus }}</label>
            </fieldset>
            <button class="button" type="submit" :disabled="busy">预演成员变更</button>
          </form>
          <form v-if="data.canManageSelected" class="account-state-form" @submit.prevent="requestPreview('account', { user, ...condition })">
            <label class="field">账号状态操作<select v-model="condition.operation"><option v-for="[value,label] in accountOps" :key="value" :value="value">{{ label }}</option></select></label>
            <label class="field">操作原因<textarea v-model.trim="condition.reason" required maxlength="300" rows="3" /></label>
            <button class="button" type="submit" :disabled="busy">预演状态变更</button>
          </form>
        </template>
      </section>
    </div>
  </template>
</template>

