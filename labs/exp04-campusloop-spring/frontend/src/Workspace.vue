<script setup>
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import Icon from './Icon.vue'
import { api, readableError } from './api.js'
import { campuses } from './catalog-options.js'

const result = ref(null)
const error = ref('')
const online = ref(null)
const request = new AbortController()
const student = reactive({ number: '', name: '', campus: campuses[0] })
const staff = reactive({ username: '', name: '', kind: 'REVIEWER', password: '' })
const credential = ref('')
const notice = ref('')
const busy = ref(false)
let timer

// 管理员看到的是在线总人数，页面隐藏时跳过本次查询。
async function refresh() {
  if (document.hidden) return
  try {
    online.value = (await api('/work/presence', { signal: request.signal })).total
  } catch {
    if (!request.signal.aborted) online.value = null
  }
}

// 名册独立于在线统计加载，新增校园成员后可以单独刷新。
async function loadRoster() {
  try {
    result.value = await api('/work/roster', { signal: request.signal })
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  }
}

// 校园名册与工作账号使用不同入参，校园准入凭据在创建完成后展示。
async function add(kind) {
  if (busy.value) return
  busy.value = true
  error.value = notice.value = credential.value = ''
  try {
    if (kind === 'student') {
      const result = await api('/work/admin/students', { method: 'POST', body: student })
      credential.value = result.credential
      notice.value = '学生已加入名单。请将此一次性凭据交给该学生。'
      Object.assign(student, { number: '', name: '' })
      await loadRoster()
    } else {
      await api('/work/admin/staff', { method: 'POST', body: staff })
      Object.assign(staff, { username: '', name: '', password: '' })
      notice.value = '工作账号已创建，可在「账号与权限」中查看。'
    }
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}

onMounted(async () => {
  refresh()
  timer = setInterval(refresh, 5000)
  await loadRoster()
})
onUnmounted(() => {
  clearInterval(timer)
  request.abort()
})
</script>

<template>
  <div class="heading-row">
    <h1>管理总览</h1>
  </div>
  <section class="online-total" aria-label="在线人数">
    <span class="notification-icon"><Icon name="person" /></span>
    <div>
      <h2>在线人数</h2>
      <p class="subtle">在线账号按用户去重</p>
    </div>
    <strong>{{ online ?? '—' }}<small v-if="online != null"> 人</small></strong>
  </section>
  <div class="section-tabs admin-shortcuts">
    <RouterLink to="/review"><Icon name="task_alt" />商品审核</RouterLink>
    <RouterLink to="/governance"><Icon name="shield" />账号与权限</RouterLink>
    <RouterLink to="/audit"><Icon name="history" />审计记录</RouterLink>
    <RouterLink to="/operations"><Icon name="settings" />运行中心</RouterLink>
    <RouterLink to="/exports"><Icon name="download" />导出任务</RouterLink>
  </div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <div v-if="notice" class="success-note" role="status">{{ notice }} <code v-if="credential">{{ credential }}</code></div>
  <p v-if="!result && !error" class="subtle" role="status">正在加载…</p>
  <section v-if="result" class="form-card roster admin-table">
    <h2>校园准入名单</h2>
    <table>
      <thead>
        <tr>
          <th>学号</th>
          <th>姓名</th>
          <th>校区</th>
          <th>账号状态</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="person in result" :key="person.number">
          <td>{{ person.number }}</td>
          <td>{{ person.name }}</td>
          <td>{{ person.campus }}</td>
          <td>{{ !person.eligible ? '暂停准入' : person.activated ? '已激活' : '待激活' }}</td>
        </tr>
      </tbody>
    </table>
  </section>
  <div v-if="result" class="governance-layout">
    <form class="form-card settings-card" @submit.prevent="add('student')">
      <h2>录入在籍学生</h2>
      <div class="form-grid">
        <label class="field">学号<input v-model.trim="student.number" inputmode="numeric" pattern="[0-9]{8,20}" required /></label>
        <label class="field">学生姓名<input v-model.trim="student.name" required maxlength="32" /></label>
        <label class="field">校区<select v-model="student.campus"><option v-for="campus in campuses" :key="campus">{{ campus }}</option></select></label>
      </div>
      <button class="button primary" :disabled="busy" type="submit">录入并生成激活凭据</button>
    </form>
    <form class="form-card settings-card" @submit.prevent="add('staff')">
      <h2>开通工作账号</h2>
      <div class="form-grid">
        <label class="field">工作账号<input v-model.trim="staff.username" pattern="[a-z][a-z0-9_]{2,23}" required autocomplete="off" /></label>
        <label class="field">显示姓名<input v-model.trim="staff.name" required maxlength="20" /></label>
        <label class="field">工作身份<select v-model="staff.kind"><option value="REVIEWER">审核员</option><option value="ADMIN">管理员</option></select></label>
        <label class="field">初始密码<input v-model="staff.password" type="password" required minlength="8" maxlength="72" autocomplete="new-password" /></label>
      </div>
      <button class="button primary" :disabled="busy" type="submit">开通工作账号</button>
    </form>
  </div>
</template>
