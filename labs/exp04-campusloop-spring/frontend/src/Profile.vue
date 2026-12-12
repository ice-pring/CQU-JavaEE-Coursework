<script setup>
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import Icon from './Icon.vue'
import ListingCard from './ListingCard.vue'
import PresenceBadge from './PresenceBadge.vue'
import TradeCreditCard from './TradeCreditCard.vue'
import { api, readableError } from './api.js'

const route = useRoute()
const profile = ref(null)
const ratings = ref(null)
const page = ref(1)
const ratingError = ref('')
const error = ref('')
watch(
  () => route.params.id,
  (id, previous, cleanup) => {
    if (!id) return
    const request = new AbortController()
    profile.value = null
    error.value = ''
    async function refresh() {
      try {
        const data = await api(`/members/${id}`, { signal: request.signal })
        if (!request.signal.aborted) profile.value = data
      } catch (failure) {
        if (failure.name !== 'AbortError' && !request.signal.aborted) error.value = readableError(failure)
      }
    }
    refresh()
    cleanup(() => request.abort())
  },
  { immediate: true },
)

// 同一路由切换到其他卖家时重置评价分页。
watch(() => route.params.id, () => { page.value = 1 })
// 评价单独分页，切换卖家或页码时取消旧请求，保留上方的资料和画像。
watch([() => route.params.id, page], async ([id], previous, cleanup) => {
  if (!id) return
  const request = new AbortController()
  cleanup(() => request.abort())
  // 换卖家时立即清掉旧评价，同一卖家内部翻页才保留旧结果等待替换。
  if (id !== previous?.[0]) ratings.value = null
  ratingError.value = ''
  try {
    ratings.value = await api(`/members/${id}/feedback?page=${page.value}`, { signal: request.signal })
  } catch (failure) {
    if (failure.name !== 'AbortError') ratingError.value = readableError(failure)
  }
}, { immediate: true })

function favorite(id, saved) {
  const item = profile.value?.items.find((item) => item.id === id)
  if (item) item.favorite = saved
}
</script>

<template>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <p v-if="!profile && !error" class="list-loading" role="status">正在加载主页…</p>
  <template v-if="profile">
    <section class="member-hero" aria-label="个人资料">
      <span class="avatar" :data-color="profile.color">{{ profile.initial }}</span>
      <div>
        <h1>{{ profile.name }}</h1>
        <p class="subtle"><Icon name="location_on" /> {{ profile.campus }}</p>
        <p v-if="profile.bio" class="subtle">{{ profile.bio }}</p>
      </div>
      <PresenceBadge :status="profile.presence" :account="Number(route.params.id)" />
    </section>
    <TradeCreditCard v-if="profile.credit" :credit="profile.credit" />
    <div class="results-head">
      <h2>正在出售</h2>
      <span class="subtle">{{ profile.items.length }} 件</span>
    </div>
    <div v-if="profile.items.length" class="product-grid">
      <ListingCard
        v-for="item in profile.items"
        :key="item.id"
        :item="item"
        @favorite="favorite"
        @hidden="profile.items = profile.items.filter(item => item.id !== $event)"
      />
    </div>
    <p v-else class="empty">暂无在售闲置。</p>
    <section class="form-card member-reviews">
      <div class="results-head"><h2>来自成交的评价</h2>
        <span v-if="ratings?.summary.count" class="subtle">{{ ratings.summary.count }} 条 · 平均 {{ ratings.summary.average }} 分</span>
      </div>
      <p v-if="ratingError" class="notice" role="alert">{{ ratingError }}</p>
      <p v-else-if="ratings && !ratings.items.length" class="subtle">还没有买家留下成交评价。</p>
      <article v-for="item in ratings?.items ?? []" :key="item.id" class="review-entry">
        <span class="notification-icon"><Icon name="star" /></span>
        <div><strong>{{ item.buyer }} · {{ item.rating }} 分</strong>
          <p>{{ item.content || '买家留下了评分。' }}</p>
          <small class="subtle">{{ item.title }} · {{ item.time }}</small></div>
      </article>
      <div v-if="ratings?.pages > 1" class="paging">
        <button class="button" :disabled="ratings.page <= 1" @click="page = ratings.page - 1">上一页</button>
        <span>{{ ratings.page }} / {{ ratings.pages }}</span>
        <button class="button" :disabled="ratings.page >= ratings.pages" @click="page = ratings.page + 1">下一页</button>
      </div>
    </section>
  </template>
</template>
