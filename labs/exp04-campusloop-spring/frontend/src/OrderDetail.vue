<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api, readableError } from './api.js'
import { showFeedback } from './feedback.js'
import { requestKey } from './request-key.js'
import { liveConnected, useLiveUpdates } from './live-updates.js'
import AddressChooser from './AddressChooser.vue'
import Icon from './Icon.vue'
import PickupPanel from './PickupPanel.vue'
import PickupMeetingCard from './PickupMeetingCard.vue'

const route = useRoute()
const returnToOrders = computed(() => {
  const from = route.query.from
  return typeof from === 'string' && from.split('?')[0] === '/orders' ? from : '/orders'
})
const detail = ref(null)
const loadError = ref('')
const actionError = ref('')
const pickupError = ref('')
const busy = ref(false)
const address = ref(0)
const carrier = ref('')
const tracking = ref('')
const evaluation = ref(null)
const evaluationError = ref('')
const rating = ref(0)
const reviewText = ref('')
const conditionMatch = ref('')
const buyerRating = ref(null)
const buyerScore = ref(0)
const buyerRatingError = ref('')
const ratingBusy = ref(false)
const snapshotDialog = ref()
const snapshotOpen = ref(false)
const snapshotIndex = ref(0)
const cancelDialog = ref()
const cancelReason = ref('')
const secondsLeft = ref(null)
let acceptEnds = 0
let countdownTimer
let previousAction
let timer
let request
let queued = false
let lastCheck = 0
const order = computed(() => detail.value?.order)
const snapshot = computed(() => detail.value?.snapshot)
const pickup = computed(() => order.value?.delivery === 'PICKUP')
const awaitingPickup = computed(() => pickup.value && order.value?.status === 'WAITING_HANDOVER')
const available = (action) => detail.value?.actions.includes(action) && secondsLeft.value !== 0
// 倒计时以服务端接单截止时间为准，浏览器时钟只用于更新显示。
const countdown = computed(() => {
  const seconds = secondsLeft.value ?? 0
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
})

function updateCountdown() {
  const previous = secondsLeft.value
  secondsLeft.value = Math.max(0, Math.ceil((acceptEnds - performance.now()) / 1000))
  if (secondsLeft.value === 0 && previous !== 0) load(true)
}

watch(detail, value => {
  clearInterval(countdownTimer)
  if (!value?.acceptDeadline) {
    secondsLeft.value = null
    return
  }
  // 截止时刻采用服务端时间差，浏览器只负责计算本次响应后的已过时长。
  const left = Date.parse(value.acceptDeadline) - Date.parse(value.serverTime)
  acceptEnds = performance.now() + left
  secondsLeft.value = Math.max(0, Math.ceil(left / 1000))
  if (left > 0) countdownTimer = setInterval(updateCountdown, 250)
})
const completedId = computed(() => order.value?.status === 'COMPLETED' ? order.value.id : 0)
watch(completedId, async (id, previous, cleanup) => {
  evaluation.value = null
  buyerRating.value = null
  evaluationError.value = buyerRatingError.value = reviewText.value = conditionMatch.value = ''
  rating.value = buyerScore.value = 0
  if (!id) return
  const pending = new AbortController()
  cleanup(() => pending.abort())
  // 卖家在订单内读取自己提交的买家评分；买家侧只读取商品评价。
  if (!order.value.buyer) {
    api(`/orders/${id}/buyer-feedback`, { signal: pending.signal }).then(data => {
      if (!pending.signal.aborted) buyerRating.value = data
    }).catch(failure => {
      if (!pending.signal.aborted) buyerRatingError.value = readableError(failure)
    })
  }
  try {
    evaluation.value = await api(`/orders/${id}/feedback`, { signal: pending.signal })
  } catch (failure) {
    if (failure.name !== 'AbortError') evaluationError.value = readableError(failure)
  }
})

async function leaveFeedback() {
  if (ratingBusy.value || !completedId.value || !rating.value) return
  ratingBusy.value = true
  evaluationError.value = ''
  const id = completedId.value
  try {
    await api(`/orders/${id}/feedback`, { method: 'POST', body: {
      rating: rating.value, content: reviewText.value.trim(),
      conditionMatched: conditionMatch.value === '' ? null : conditionMatch.value === 'matches',
    } })
    showFeedback('评价已提交')
    const record = await api(`/orders/${id}/feedback`)
    if (id === completedId.value) evaluation.value = record
  } catch (failure) {
    evaluationError.value = readableError(failure)
  } finally {
    ratingBusy.value = false
  }
}
async function rateBuyer() {
  if (ratingBusy.value || !completedId.value || !buyerScore.value) return
  const id = completedId.value
  const score = buyerScore.value
  ratingBusy.value = true
  buyerRatingError.value = ''
  try {
    await api(`/orders/${id}/buyer-feedback`, { method: 'POST', body: { rating: score } })
    if (id === completedId.value) buyerRating.value = { rating: score }
    showFeedback('买家评分已提交')
  } catch (failure) {
    if (id === completedId.value) buyerRatingError.value = readableError(failure)
  } finally {
    ratingBusy.value = false
  }
}

// 将服务端事件与预约、履约进展按时间组织，保持可追溯的交易过程。
const timeline = computed(() => [
  '等待接单',
  pickup.value ? '见面交接' : '卖家发货',
  '买家确认',
  '交易完成',
])
const phase = computed(() =>
  ['REQUESTED', 'WAITING_HANDOVER', 'WAITING_CONFIRMATION', 'COMPLETED'].indexOf(order.value?.status),
)
const next = computed(() => {
  if (!order.value) return ''
  const buyer = order.value.buyer
  return (
    {
      REQUESTED: buyer ? '卖家接单后可以安排交付。' : '接单后即可安排交付或发货。',
      WAITING_HANDOVER: pickup.value
        ? buyer
          ? '验货后出示交接码，卖家核验后由你确认收货。'
          : '与买家见面后，核验买家出示的交接码。'
        : buyer
          ? '卖家填写运单后可查看物流信息。'
          : '填写寄件地址与运单后确认发货。',
      WAITING_CONFIRMATION: buyer ? '核对商品后，确认完成交易。' : '等待买家核对商品并确认。',
    }[order.value.status] || ''
  )
})

async function load(silent = false) {
  // 正在提交动作或读取详情时合并推送，等本次请求结束再补读一次。
  if (silent && (busy.value || request)) {
    queued = true
    return
  }
  lastCheck = Date.now()
  request?.abort()
  const pending = new AbortController()
  request = pending
  const id = route.params.id
  try {
    const result = await api(`/orders/${id}`, { signal: pending.signal })
    if (request === pending) {
      detail.value = result
      loadError.value = ''
    }
  } catch (failure) {
    if (!silent && failure.name !== 'AbortError') loadError.value = readableError(failure)
  } finally {
    if (request === pending) {
      request = undefined
      flushUpdate()
    }
  }
}
function flushUpdate() {
  if (queued && !busy.value && !request && route.params.id) {
    queued = false
    load(true)
  }
}
useLiveUpdates(kinds => {
  if (kinds.has('order') || kinds.has('sync')) load(true)
})

watch(
  () => route.params.id,
  (id) => {
    if (!id) return
    snapshotDialog.value?.close()
    snapshotOpen.value = false
    cancelDialog.value?.close()
    queued = false
    detail.value = null
    actionError.value = pickupError.value = loadError.value = ''
    previousAction = null
    cancelReason.value = ''
    address.value = 0
    carrier.value = tracking.value = ''
    load()
  },
  { immediate: true },
)
onMounted(() => {
  timer = setInterval(() => {
    // 实时连接正常时低频校准，断线时加快读取订单状态。
    if (!document.hidden && (!liveConnected.value || Date.now() - lastCheck >= 24000)) load(true)
  }, 8000)
})
onUnmounted(() => {
  clearInterval(timer)
  clearInterval(countdownTimer)
  queued = false
  request?.abort()
})

async function act(action, options = {}) {
  if (busy.value) return
  request?.abort()
  busy.value = true
  pickupError.value = actionError.value = ''
  const id = order.value.id
  const command = { action, version: detail.value.version, ...options }
  // 同一份提交内容重试时沿用原凭据，避免发货或交接被重复记账。
  const identity = JSON.stringify([id, command])
  if (previousAction?.identity !== identity) previousAction = { identity, key: requestKey() }
  try {
    const result = await api(`/orders/${id}/actions`, {
      method: 'POST',
      body: { ...command, key: previousAction.key },
    })
    if (Number(route.params.id) === id) detail.value = result
    const confirmation = {
      accept: '已接单',
      handover: options.pickupCode ? '交接码验证成功，等待买家确认' : '发货信息已保存',
      confirm: '已确认收货，交易已完成',
      cancel: '交易已取消',
    }
    showFeedback(confirmation[action])
    previousAction = null
    return true
  } catch (failure) {
    if (Number(route.params.id) !== id) return false
    if (options.pickupCode)
      pickupError.value = readableError(failure)
    else actionError.value = readableError(failure)
    if (failure.status === 409) await load()
    // 回执丢失或提交结果待核验时，先读取订单的最新状态。
    else if (failure.uncertain) queued = true
  } finally {
    busy.value = false
    flushUpdate()
  }
}

// 弹窗使用订单详情里的历史快照，每次打开从第一张图片开始。
async function openSnapshot() {
  snapshotIndex.value = 0
  snapshotOpen.value = true
  await nextTick()
  if (snapshotOpen.value && !snapshotDialog.value.open) snapshotDialog.value.showModal()
}

function askCancel() {
  actionError.value = ''
  cancelDialog.value.showModal()
}

async function cancelOrder() {
  if (!available('cancel')) return
  // 原因是提交内容的一部分。同一原因重试沿用原凭据，改选原因后重新计算。
  const success = await act('cancel', cancelReason.value ? { cancellationReason: cancelReason.value } : {})
  if (success || !available('cancel')) cancelDialog.value?.close()
}
</script>

<template>
  <RouterLink class="back-link" :to="returnToOrders"><Icon name="arrow_back" /> 我的交易</RouterLink>
  <p v-if="loadError" class="notice" role="alert">{{ loadError }}</p>
  <p v-else-if="!order" class="list-loading" role="status">正在加载订单…</p>
  <div v-else class="order-layout">
    <section class="form-card order-header">
      <div class="heading-row">
        <div>
          <p class="subtle">{{ order.number }} · {{ order.deliveryLabel }}</p>
          <h1>{{ order.statusLabel }}</h1>
        </div>
        <button type="button" class="icon-button" aria-label="刷新订单" :disabled="busy" @click="load()">
          <Icon name="refresh" />
        </button>
      </div>
      <div v-if="phase >= 0" class="order-steps" aria-label="订单进度">
        <span
          v-for="(label, index) in timeline"
          :key="label"
          :class="{ reached: index <= phase }"
          :aria-current="index === phase ? 'step' : undefined"
          ><i></i>{{ label }}</span
        >
      </div>
      <p v-if="next" class="subtle">{{ next }}</p>
      <div v-if="secondsLeft !== null" class="order-countdown">
        <Icon name="schedule" />
        <p v-if="secondsLeft > 0">接单剩余 <strong>{{ countdown }}</strong><span>超时后系统会释放预订</span></p>
        <p v-else role="status">接单时限已到，正在更新订单状态。</p>
      </div>
      <p v-if="order.status === 'CANCELLED'" class="subtle">{{ order.updated }} · 已结束这笔订单，商品预订已释放。</p>
      <div class="order-product">
        <div>
          <strong>{{ order.title }}</strong>
          <p class="subtle">
            {{ detail.campus }}<template v-if="pickup && detail.pickup"> · {{ detail.pickup }}</template>
          </p>
        </div>
        <div class="order-product-actions">
          <strong class="price">¥ {{ order.price }}</strong>
          <button v-if="snapshot" type="button" class="text-action" @click="openSnapshot">查看商品快照</button>
        </div>
      </div>
      <div class="order-peer">
        <RouterLink class="profile-link" :to="`/members/${detail.peerId}`"
          >{{ order.buyer ? '卖家' : '买家' }} · {{ detail.peer }}<small class="credit-link-caption">查看信用</small></RouterLink
        ><RouterLink class="button" :to="{ path: '/messages', query: { order: order.id } }"
          ><Icon name="forum" /> 聊一聊</RouterLink
        >
      </div>
    </section>
    <PickupMeetingCard v-if="pickup" :key="order.id" :order-id="order.id" />
    <section v-if="!pickup" class="form-card order-shipment">
      <h2>配送信息</h2>
      <p>{{ detail.fulfillment.receiverName }} · {{ detail.fulfillment.receiverAddress }}</p>
      <p v-if="detail.fulfillment.tracking">
        {{ detail.fulfillment.carrier }} · {{ detail.fulfillment.tracking }}
      </p>
    </section>
    <PickupPanel
      v-if="awaitingPickup"
      :key="order.id"
      :order-id="order.id"
      :buyer="order.buyer"
      :busy="busy"
      :error="pickupError"
      @verify="act('handover', { pickupCode: $event })"
    />
    <section v-if="!pickup && available('handover')" class="form-card shipping-panel">
      <h2>确认发货</h2>
      <AddressChooser v-model="address" purpose="sender" />
      <form
        @submit.prevent="act('handover', { shipping: { senderAddressId: address, carrier, tracking } })"
      >
        <div class="form-grid">
          <label class="field">快递公司<input v-model="carrier" required maxlength="40" /></label
          ><label class="field"
            >运单号<input v-model="tracking" required minlength="6" maxlength="40"
          /></label>
        </div>
        <button class="button primary" type="submit" :disabled="busy || !address">确认发货</button>
      </form>
    </section>
    <p v-if="actionError" class="notice" role="alert">{{ actionError }}</p>
    <section v-if="completedId" class="form-card feedback-card">
      <h2>成交评价</h2>
      <p v-if="evaluationError" class="notice" role="alert">{{ evaluationError }}</p>
      <p v-else-if="!evaluation" class="subtle" role="status">正在加载评价…</p>
      <template v-if="evaluation?.id">
        <p><strong class="price">{{ evaluation.rating }} / 5</strong> · {{ evaluation.buyer }} · {{ evaluation.time }}</p>
        <p>{{ !evaluation.visible ? '该评价已隐藏。' : evaluation.content || '买家留下了评分。' }}</p>
      </template>
      <form v-else-if="evaluation && order.buyer" @submit.prevent="leaveFeedback">
        <fieldset class="inline-options">
          <legend>本次交易体验评分</legend>
          <label v-for="value in 5" :key="value"><input v-model="rating" type="radio" :value="value" />{{ value }} 分</label>
        </fieldset>
        <label class="field">实际成色与商品快照是否相符（选填）
          <select v-model="conditionMatch">
            <option value="">请选择</option>
            <option value="matches">相符</option>
            <option value="differs">有出入</option>
          </select>
        </label>
        <label class="field">评价内容（选填）<textarea v-model="reviewText" maxlength="500" rows="3" /></label>
        <button class="button primary" type="submit" :disabled="!rating || ratingBusy"><Icon name="star" />提交评价</button>
      </form>
      <p v-else-if="evaluation" class="subtle">等待买家留下成交评价。</p>
      <div v-if="!order.buyer" class="buyer-feedback">
        <h3>给买家评分</h3>
        <p v-if="buyerRatingError" class="notice" role="alert">{{ buyerRatingError }}</p>
        <p v-if="buyerRating?.rating" class="subtle">你给买家打了 {{ buyerRating.rating }} 分。</p>
        <form v-else-if="buyerRating" @submit.prevent="rateBuyer">
          <fieldset class="inline-options">
            <legend>按本次交易的沟通与履约体验评分</legend>
            <label v-for="value in 5" :key="value"><input v-model="buyerScore" type="radio" :value="value" />{{ value }} 分</label>
          </fieldset>
          <button class="button primary" type="submit" :disabled="!buyerScore || ratingBusy">提交买家评分</button>
        </form>
      </div>
    </section>
    <div class="action-row order-actions">
      <button
        v-if="available('cancel')"
        type="button"
        class="button"
        :disabled="busy"
        @click="askCancel"
      >
        取消交易</button
      ><button
        v-if="available('accept')"
        type="button"
        class="button primary"
        :disabled="busy"
        @click="act('accept')"
      >
        确认接单</button
      ><button
        v-if="available('confirm')"
        type="button"
        class="button primary"
        :disabled="busy"
        @click="act('confirm')"
      >
        确认收货
      </button>
    </div>
    <section v-if="detail.events?.length" class="form-card order-events" aria-labelledby="order-events-title">
      <h2 id="order-events-title">交易时间线</h2>
      <ol>
        <li v-for="event in detail.events" :key="event.id">
          <div><strong>{{ event.label }}</strong><span class="subtle">{{ event.time }} · {{ event.actor }}</span></div>
          <p v-if="event.description" class="subtle">{{ event.description }}</p>
        </li>
      </ol>
    </section>
  </div>
  <dialog ref="snapshotDialog" class="picker order-snapshot" aria-labelledby="snapshot-title" @close="snapshotOpen = false">
    <div v-if="snapshotOpen && snapshot" class="order-snapshot-body">
      <div class="picker-header">
        <div><h2 id="snapshot-title">下单时的商品快照</h2><p class="subtle">{{ order.number }} · {{ order.created }}</p></div>
        <button class="icon-button" type="button" aria-label="关闭商品快照" @click="snapshotDialog.close()"><Icon name="close" /></button>
      </div>
      <div class="order-snapshot-grid">
        <div class="order-snapshot-gallery">
          <img class="order-snapshot-photo" :src="snapshot.photos[snapshotIndex]" :alt="`${order.title}，下单时的照片 ${snapshotIndex + 1}`" />
          <div v-if="snapshot.photos.length > 1" class="order-snapshot-thumbnails" aria-label="快照照片">
            <button v-for="(photo, index) in snapshot.photos" :key="photo" type="button"
              :aria-label="`查看快照照片 ${index + 1}`" :aria-pressed="snapshotIndex === index" @click="snapshotIndex = index">
              <img :src="photo" alt="" loading="lazy" />
            </button>
          </div>
        </div>
        <div class="order-snapshot-copy">
          <h3>{{ order.title }}</h3>
          <strong class="price">¥ {{ order.price }}</strong>
          <p class="subtle">{{ [snapshot.condition, snapshot.category, snapshot.model, detail.campus].filter(Boolean).join(' · ') }}</p>
          <p v-if="snapshot.description" class="snapshot-description">{{ snapshot.description }}</p>
          <p v-if="snapshot.defects" class="snapshot-description">瑕疵说明：{{ snapshot.defects }}</p>
        </div>
      </div>
    </div>
  </dialog>
  <dialog ref="cancelDialog" class="picker" aria-labelledby="cancel-order-title">
    <h2 id="cancel-order-title">取消这笔交易？</h2>
    <p>{{ order?.title }}</p>
    <p class="subtle">取消后会释放这件商品的预订，并通知对方。订单记录仍可在「我的交易」查看。</p>
    <label class="field cancel-reason">取消原因（选填）
      <select v-model="cancelReason" :disabled="busy">
        <option value="">请选择</option>
        <option value="PERSONAL_CHANGE">我的计划有变</option>
        <option value="SCHEDULING">时间或配送安排不合适</option>
        <option value="MUTUAL">双方协商取消</option>
        <option value="OTHER">其他</option>
      </select>
    </label>
    <p v-if="actionError" class="notice" role="alert">{{ actionError }}</p>
    <div class="action-row">
      <button class="button" type="button" autofocus :disabled="busy" @click="cancelDialog.close()">继续交易</button>
      <button class="button danger-action" type="button" :disabled="busy || !available('cancel')" @click="cancelOrder">
        {{ busy ? '正在取消…' : '确认取消' }}
      </button>
    </div>
  </dialog>
</template>

<style scoped>
.buyer-feedback { border-top: 1px solid var(--line); margin-top: 16px; padding-top: 14px; }
.buyer-feedback h3 { margin-bottom: 6px; font-size: 1rem; }
.credit-link-caption { display: inline-block; color: var(--muted); margin-inline-start: 8px; }
.cancel-reason { margin-block: 10px; }
</style>
