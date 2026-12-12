<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import { api, readableError, readSession } from './api.js'
import { campuses } from './catalog-options.js'
import { showFeedback } from './feedback.js'

const route = useRoute()
const router = useRouter()
const view = computed(() => route.meta.view)
const result = ref(null)
const error = ref('')
const saving = ref(false)
const page = ref(1)
const revision = ref(0)
const profile = reactive({ name: '', campus: '', color: '', bio: '', version: 0 })
const emptyAddress = () => ({ id: 0, recipient: '', phone: '', region: '', detail: '', preferred: false, version: 0 })
const address = ref(null)
const pending = ref(null)
const removeDialog = ref()
const colors = [['mint', '主题蓝'], ['blue', '浅蓝'], ['peach', '暖橘'], ['lavender', '淡紫']]

watch(view, () => {
  page.value = 1
  address.value = null
})
// 三个子页共享同一组件，离开旧页时取消其请求，避免迟到的响应覆盖新页。
watch([view, page, revision], async ([current, currentPage], last, cleanup) => {
  if (!['hidden', 'profile', 'addresses'].includes(current)) return
  const request = new AbortController()
  cleanup(() => request.abort())
  if (current !== last?.[0]) result.value = null
  if (current !== last?.[0] || currentPage !== last?.[1]) error.value = ''
  const path = current === 'hidden' ? `/me/hidden?page=${page.value}` : `/me/${current}`
  try {
    const data = await api(path, { signal: request.signal })
    if (request.signal.aborted) return
    result.value = data
    if (current === 'profile') Object.assign(profile, data)
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  }
}, { immediate: true })

// 保存与删除共用忙碌状态和反馈处理，成功后递增版本以刷新当前子页。
async function run(action, confirmation) {
  if (saving.value) return
  saving.value = true
  error.value = ''
  try {
    await action()
    showFeedback(confirmation)
    revision.value++
  } catch (failure) {
    error.value = readableError(failure)
    if (failure.status === 409 && view.value !== 'profile') revision.value++
  } finally {
    saving.value = false
  }
}

function saveProfile() {
  return run(async () => {
    await api('/me/profile', { method: 'PUT', body: profile })
    await readSession()
    await router.push('/account')
  }, '资料已保存')
}
function saveAddress(data = address.value) {
  return run(async () => {
    await api(data.id ? `/me/addresses/${data.id}` : '/me/addresses',
      { method: data.id ? 'PUT' : 'POST', body: data })
    address.value = null
  }, '地址已保存')
}
// 删除动作以打开确认框时选中的地址为准。
function deleteAddress() {
  const item = pending.value
  return run(async () => {
    await api(`/me/addresses/${item.id}?version=${item.version}`, { method: 'DELETE' })
    if (address.value?.id === item.id) address.value = null
    removeDialog.value.close()
  }, '地址已删除')
}
function restore(item) {
  return run(() => api(`/me/hidden/${item.id}`, { method: 'PUT', body: { hidden: false } }), '商品已恢复显示')
}
</script>

<template>
  <RouterLink class="back-link" to="/account"><Icon name="arrow_back" />个人中心</RouterLink>
  <div class="heading-row">
    <h1>{{ route.meta.title }}</h1>
    <button v-if="view === 'addresses'" class="button primary" type="button" @click="address = emptyAddress()">
      <Icon name="add" />新增地址
    </button>
  </div>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="!result && !error" class="subtle" role="status">正在加载…</p>
  <form v-if="view === 'profile' && result" class="form-card settings-card" @submit.prevent="saveProfile">
    <div class="form-grid">
      <label class="field">昵称<input v-model.trim="profile.name" required maxlength="20" /></label>
      <label class="field">所在校区<select v-model="profile.campus" required><option v-for="campus in campuses" :key="campus">{{ campus }}</option></select></label>
    </div>
    <fieldset class="inline-options">
      <legend>头像颜色</legend>
      <label v-for="[value, label] in colors" :key="value">
        <input v-model="profile.color" type="radio" :value="value" required />
        <span class="avatar mini-avatar" :data-color="value">{{ profile.name.trim().charAt(0) || '新' }}</span>{{ label }}
      </label>
    </fieldset>
    <label class="field">个人简介<textarea v-model="profile.bio" maxlength="200" rows="4" placeholder="在公开主页介绍一下自己" /></label>
    <div class="action-row"><RouterLink class="button" to="/account">取消</RouterLink>
      <button class="button primary" type="submit" :disabled="saving">保存资料</button></div>
  </form>
  <template v-else-if="view === 'addresses'">
    <div v-if="result" class="manage-list">
      <p v-if="!result.length && !address" class="empty">暂无地址，可添加常用的收寄地址。</p>
      <article v-for="item in result" :key="item.id" class="form-card settings-line">
        <div><h2>{{ item.recipient }} <span v-if="item.preferred" class="status-chip">默认</span></h2>
          <p>{{ item.region }} {{ item.detail }}</p><small class="subtle">{{ item.phone }}</small></div>
        <div class="management-actions">
          <button v-if="!item.preferred" class="button" type="button" :disabled="saving"
            @click="saveAddress({ ...item, preferred: true })">设为默认</button>
          <button class="button" type="button" :disabled="saving" @click="address = { ...item }">编辑</button>
          <button class="button danger-action" type="button" :disabled="saving"
            @click="pending = item; removeDialog.showModal()">删除</button>
        </div>
      </article>
    </div>
    <form v-if="address" class="form-card settings-card" @submit.prevent="saveAddress()">
      <h2>{{ address.id ? '编辑地址' : '添加地址' }}</h2>
      <div class="form-grid">
        <label class="field">联系人<input v-model.trim="address.recipient" required maxlength="32" /></label>
        <label class="field">手机号<input v-model.trim="address.phone" type="tel" required maxlength="14" /></label>
        <label class="field">省市区<input v-model.trim="address.region" required maxlength="100" /></label>
        <label class="field">详细地址<input v-model.trim="address.detail" required maxlength="180" /></label>
      </div>
      <label class="unread-switch"><input v-model="address.preferred" type="checkbox" />设为默认地址</label>
      <div class="action-row">
        <button class="button" type="button" :disabled="saving" @click="address = null">取消</button>
        <button class="button primary" type="submit" :disabled="saving">保存地址</button>
      </div>
    </form>
  </template>
  <template v-else-if="view === 'hidden' && result">
    <p v-if="!result.items.length" class="empty">暂时没有隐藏的商品。</p>
    <div v-else class="manage-list">
      <article v-for="item in result.items" :key="item.id" class="form-card settings-line">
        <div><h2>{{ item.title }}</h2><p class="subtle">{{ item.time }}设为不感兴趣</p></div>
        <button class="button" type="button" :disabled="saving" @click="restore(item)">恢复显示</button>
      </article>
    </div>
    <div v-if="result.pageCount > 1" class="paging">
      <button class="button" :disabled="result.page <= 1" @click="page = result.page - 1">上一页</button>
      <span>{{ result.page }} / {{ result.pageCount }}</span>
      <button class="button" :disabled="result.page >= result.pageCount" @click="page = result.page + 1">下一页</button>
    </div>
  </template>
  <dialog ref="removeDialog" class="picker" aria-labelledby="remove-address-title">
    <h2 id="remove-address-title">删除此地址？</h2>
    <p>现有订单继续使用各自保存的地址。</p>
    <p v-if="saving === false && error" class="notice" role="alert">{{ error }}</p>
    <div class="action-row">
      <button class="button" type="button" autofocus :disabled="saving" @click="removeDialog.close()">取消</button>
      <button class="button primary" type="button" :disabled="saving" @click="deleteAddress">确认删除</button>
    </div>
  </dialog>
</template>
