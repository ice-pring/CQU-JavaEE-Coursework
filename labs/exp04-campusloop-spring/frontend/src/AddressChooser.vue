<script setup>
import { onMounted, reactive, ref } from 'vue'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'

const props = defineProps({ purpose: { type: String, required: true } })
const chosen = defineModel({ type: Number, default: 0 })
const addresses = ref([])
const editing = ref(false)
const busy = ref(true)
const error = ref('')
const draft = reactive({ recipient: '', phone: '', region: '', detail: '' })

// 地址列表更新后优先保留当前选择，再用可用的默认地址补齐。
async function load(id = chosen.value) {
  addresses.value = await api(`/me/addresses?forTrade=${props.purpose}`)
  const found = addresses.value.find((item) => item.id === id || (!id && item.preferred))
  chosen.value = found?.id ?? addresses.value[0]?.id ?? 0
}
onMounted(async () => {
  try {
    await load()
    editing.value = addresses.value.length === 0
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
})

// 保存地址并刷新选择项，同一表单可以直接完成快递下单前的地址录入。
async function save() {
  error.value = ''
  busy.value = true
  try {
    const item = await api('/me/addresses', { method: 'POST', body: draft })
    await load(item.id)
    editing.value = false
    showFeedback('地址已保存并选用')
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="address-chooser">
    <label v-if="addresses.length" class="field"
      >{{ purpose === 'sender' ? '寄件地址' : '收货地址' }}
      <select v-model.number="chosen">
        <option v-for="item in addresses" :key="item.id" :value="item.id">
          {{ item.recipient }} · {{ item.region }} {{ item.detail }}
        </option>
      </select>
    </label>
    <button v-if="!editing" class="button" type="button" :disabled="busy" @click="editing = true">
      新增地址
    </button>
    <form v-if="editing" class="address-fields" @submit.prevent="save">
      <div class="form-grid">
        <label class="field">联系人<input v-model="draft.recipient" required maxlength="32" /></label>
        <label class="field"
          >手机号<input v-model="draft.phone" type="tel" required maxlength="14"
        /></label>
        <label class="field">省市区<input v-model="draft.region" required maxlength="100" /></label>
        <label class="field">详细地址<input v-model="draft.detail" required maxlength="180" /></label>
      </div>
      <button class="button" type="submit" :disabled="busy">保存地址</button>
    </form>
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
  </div>
</template>
