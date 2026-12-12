<script setup>
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'
import { requestKey } from './request-key.js'
import AddressChooser from './AddressChooser.vue'

const props = defineProps({ detail: { type: Object, required: true } })
const emit = defineEmits(['conflict', 'close'])
const router = useRouter()
const method = ref(props.detail.pickupSupported ? 'PICKUP' : 'COURIER')
const address = ref(0)
const busy = ref(false)
const error = ref('')
const uncertain = ref(false)
const total = computed(() => props.detail.product.price)
let key = requestKey()
// 原条件下重试复用提交键，配送方式或地址改变才生成新的提交键。
watch(
  [method, address],
  () => {
    key = requestKey()
  },
  { flush: 'sync' },
)

// 一次下单使用同一提交键，遇到响应中断时可以先核对订单或安全重试。
async function checkout() {
  const { product, contentVersion } = props.detail
  busy.value = true
  error.value = ''
  uncertain.value = false
  try {
    const result = await api('/orders', {
      method: 'POST',
      body: {
        listingId: product.id,
        contentVersion,
        method: method.value,
        // 只有快递订单需要提交地址簿编号，自提按商品和预约流程交接。
        addressId: method.value === 'COURIER' ? address.value : 0,
        key,
      },
    })
    await router.push(`/orders/${result.id}`)
    showFeedback('交易申请已发出，等待卖家接单')
  } catch (failure) {
    if (failure.status === 409) emit('conflict', readableError(failure))
    else {
      error.value = readableError(failure)
      // 回执待确认时显示购买记录入口，买家可先核对是否已有订单。
      uncertain.value = failure.uncertain === true
    }
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="checkout-panel" aria-label="发起交易">
    <h2>发起交易</h2>
    <div class="segmented" aria-label="选择交易方式">
      <button
        v-if="detail.pickupSupported"
        type="button"
        :disabled="busy"
        :aria-pressed="method === 'PICKUP'"
        @click="method = 'PICKUP'"
      >
        校内自提
      </button>
      <button
        v-if="detail.courierSupported"
        type="button"
        :disabled="busy"
        :aria-pressed="method === 'COURIER'"
        @click="method = 'COURIER'"
      >
        快递配送
      </button>
    </div>
    <p v-if="method === 'PICKUP'" class="subtle">约在{{ detail.pickupPoint }}见面，验货后出示交接码。</p>
    <AddressChooser v-else v-model="address" purpose="receiver" />
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
    <RouterLink v-if="uncertain" class="back-link" :to="{ path: '/orders', query: { side: 'buying' } }">
      查看我的购买记录
    </RouterLink>
    <div class="action-row">
      <button type="button" class="button" :disabled="busy" @click="emit('close')">返回</button
      ><button
        type="button"
        class="button primary"
        :disabled="busy || (method === 'COURIER' && !address)"
        @click="checkout"
      >
        {{ busy ? '正在提交…' : `确认预订 · ¥ ${total}` }}
      </button>
    </div>
  </section>
</template>
