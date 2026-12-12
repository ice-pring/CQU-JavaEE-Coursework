<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import Icon from './Icon.vue'
import Checkout from './Checkout.vue'
import { accountHome, api, readableError, session } from './api.js'

const route = useRoute()
const detail = ref(null)
const selected = ref(0)
const unavailable = ref('')
const reviewError = ref('')
const reason = ref('')
const history = ref(null)
const historyError = ref('')
const reviewReceipt = ref('')
const busy = ref(false)
const checkout = ref(false)
const conflict = ref('')
let request
const staff = computed(() => ['REVIEWER', 'ADMIN'].includes(session.account?.kind))
const review = computed(
  () =>
    staff.value &&
    detail.value?.product.status === 'PENDING_REVIEW',
)
const canStart = computed(
  () =>
    session.account?.kind === 'MEMBER' &&
    !detail.value?.own &&
    detail.value?.product.status === 'AVAILABLE',
)

async function reservationChanged(message) {
  checkout.value = false
  conflict.value = message
  await load(route.params.id)
  if (detail.value?.product.status === 'RESERVED') conflict.value = '这件商品刚刚被其他买家预订。'
}
// 根据详情入口恢复原来的列表筛选，工作台进入时则回到审核入口。
const returnLink = computed(() => {
  const from = route.query.from
  const allowed = session.account?.kind === 'MEMBER' ? ['/market', '/favorites', '/mine'] : ['/review']
  // 返回原列表页和筛选条件，只接受当前身份可进入的本地路由。
  if (typeof from === 'string' && allowed.includes(from.split('?')[0])) return from
  return detail.value?.own ? '/mine' : accountHome()
})

async function load(id) {
  request?.abort()
  const pending = new AbortController()
  request = pending
  try {
    const result = await api(`/listings/${id}`, { signal: pending.signal })
    // 详情响应可能晚于切换商品，只更新仍属于当前请求的页面。
    if (request === pending) {
      detail.value = result
      selected.value = 0
      if (staff.value) {
        try {
          const events = await api(`/listings/${id}/history`, { signal: pending.signal })
          if (request === pending) history.value = events
        } catch (failure) {
          if (request === pending && failure.name !== 'AbortError') historyError.value = readableError(failure)
        }
      }
    }
  } catch (error) {
    if (request === pending && error.name !== 'AbortError') unavailable.value = readableError(error)
  }
}
watch(
  () => route.params.id,
  (id) => {
    if (!id) return
    detail.value = null
    history.value = null
    historyError.value = reviewReceipt.value = ''
    checkout.value = false
    conflict.value = ''
    unavailable.value = reviewError.value = reason.value = ''
    load(id)
  },
  { immediate: true },
)
onUnmounted(() => request?.abort())

// 审批携带行版本和内容版本，避免在旧页面上确认卖家已经更新的内容。
async function decide(decision) {
  if (decision === 'reject' && !reason.value.trim()) {
    reviewError.value = '请填写卖家可以据此修改的具体建议。'
    return
  }
  reviewError.value = ''
  busy.value = true
  const { rowVersion, contentVersion, product } = detail.value
  try {
    await api(`/work/reviews/${product.id}`, {
      method: 'POST',
      body: { rowVersion, contentVersion, decision, reason: reason.value },
    })
    reviewReceipt.value = decision === 'approve' ? '审核已通过，商品已上架。' : '已退回，卖家可查看修改意见。'
    await load(product.id)
  } catch (error) {
    reviewError.value = readableError(error)
    if (error.status === 409) await load(product.id)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <RouterLink class="back-link" :to="returnLink"><Icon name="arrow_back" />返回</RouterLink>
  <p v-if="unavailable" class="notice" role="alert">{{ unavailable }}</p>
  <p v-else-if="!detail" class="subtle" role="status">正在加载商品…</p>
  <template v-else>
    <p v-if="reviewReceipt" class="success-note" role="status">{{ reviewReceipt }}</p>
    <article class="detail-layout">
      <section class="gallery" aria-label="商品照片">
        <img
          class="main-photo"
          :src="detail.photos[selected]"
          :alt="`${detail.product.title}，照片 ${selected + 1}`"
        />
        <div class="thumbnails" v-if="detail.photos.length > 1">
          <button
            v-for="(photo, index) in detail.photos"
            :key="photo"
            type="button"
            :aria-label="`第 ${index + 1} 张照片`"
            :aria-pressed="selected === index"
            @click="selected = index"
          >
            <img :src="photo" alt="" />
          </button>
        </div>
      </section>
      <section class="detail-copy">
        <span class="status-chip">{{ detail.product.statusLabel }}</span>
        <h1>{{ detail.product.title }}</h1>
        <strong class="price"><small>¥</small> {{ detail.product.price }}</strong>
        <div class="detail-traits">
          <span>{{ detail.product.condition }}</span
          ><span v-if="detail.product.model">{{ detail.product.model }}</span
          ><span>{{ detail.product.categoryLabel }}</span>
        </div>
        <RouterLink
          v-if="session.account?.kind === 'MEMBER'"
          class="seller-row profile-link"
          :to="`/members/${detail.sellerProfile}`"
        >
          <span class="avatar">{{ detail.product.sellerInitial }}</span
          ><span
            >{{ detail.product.seller }}<small>{{ detail.product.campus }} · 查看卖家信用</small></span
          >
          <Icon name="chevron_right" />
        </RouterLink>
        <div v-else class="seller-row">
          <span class="avatar">{{ detail.product.sellerInitial }}</span
          ><span
            >{{ detail.product.seller }}<small>{{ detail.product.campus }}</small></span
          >
        </div>
        <dl class="facts">
          <dt>交易方式</dt>
          <dd>{{ detail.delivery }}</dd>
          <template v-if="detail.pickupPoint"
            ><dt>自提地点</dt>
            <dd>{{ detail.pickupPoint }}</dd></template
          >
        </dl>
        <p v-if="conflict" class="notice" role="alert">{{ conflict }}</p>
        <Checkout
          v-if="checkout && canStart"
          :detail="detail"
          @close="checkout = false"
          @conflict="reservationChanged"
        />
        <div v-else-if="canStart" class="detail-actions">
          <RouterLink class="button" :to="{ path: '/messages', query: { listing: detail.product.id } }"
            ><Icon name="forum" /> 聊一聊</RouterLink
          >
          <button class="button primary" type="button" @click="checkout = true">
            <Icon name="handshake" /> 发起交易
          </button>
        </div>
        <h2>商品描述</h2>
        <p class="description">{{ detail.description }}</p>
        <template v-if="detail.defects"
          ><h2>使用痕迹</h2>
          <p class="description">{{ detail.defects }}</p></template
        >
      </section>
    </article>
    <section v-if="review" class="form-card review-card">
      <h2>审核商品</h2>
      <label class="field"
        >审核说明<textarea
          v-model="reason"
          rows="3"
          maxlength="500"
          placeholder="退回时填写具体的修改建议"
        />
      </label>
      <p v-if="reviewError" class="notice" role="alert">{{ reviewError }}</p>
      <div class="action-row">
        <button class="button" type="button" :disabled="busy" @click="decide('reject')">退回修改</button
        ><button class="button primary" type="button" :disabled="busy" @click="decide('approve')">
          <Icon name="check" /> 审核通过
        </button>
      </div>
    </section>
    <section v-if="staff" class="form-card review-card">
      <h2>发布与审核记录</h2>
      <p v-if="historyError" class="notice" role="alert">{{ historyError }}</p>
      <p v-else-if="!history?.length" class="subtle">{{ history ? '暂无审核记录。' : '正在加载记录…' }}</p>
      <ol v-else class="history-list">
        <li v-for="(event, index) in history" :key="index">
          <strong>{{ event.label }}</strong><small>{{ event.time }} · {{ event.actor }} · 第{{ event.version }}版</small>
          <p v-if="event.reason">{{ event.reason }}</p>
        </li>
      </ol>
      <RouterLink class="button" to="/review"><Icon name="arrow_back" />返回审核工作台</RouterLink>
    </section>
    <p v-else-if="reviewError" class="notice" role="alert">{{ reviewError }}</p>
  </template>
</template>
