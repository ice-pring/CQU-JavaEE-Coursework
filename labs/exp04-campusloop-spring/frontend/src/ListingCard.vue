<script setup>
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import Icon from './Icon.vue'
import { api, readableError, session } from './api.js'
import { showFeedback } from './feedback.js'

const props = defineProps({ item: { type: Object, required: true }, score: Object })
const route = useRoute()
const emit = defineEmits(['favorite', 'hidden'])
const busy = ref(false)
const menu = ref()
const member = computed(() => session.account?.kind === 'MEMBER')
const own = computed(() => member.value && session.account.id === props.item.sellerProfile)
// 进入详情时携带列表来源和筛选条件，返回后可以继续原先的浏览位置。
const detailPath = computed(() => ({
  path: `/listings/${props.item.id}`,
  query: { from: route.fullPath },
}))
const attributes = computed(() => [props.item.condition, props.item.model, props.item.wear].filter(Boolean))
async function copyListing() {
  try {
    await navigator.clipboard.writeText(new URL(detailPath.value.path, location.origin).href)
  } catch {
    showFeedback('复制失败，可以打开商品详情后复制地址。', 'error')
    return
  }
  showFeedback('商品链接已复制')
  if (!menu.value) return
  menu.value.open = false
  menu.value.querySelector('summary').focus({ preventScroll: true })
}
// 待保存状态由请求期间锁定，只有服务端确认后才通知列表更新红心。
async function save() {
  if (busy.value) return
  busy.value = true
  const next = !props.item.favorite
  try {
    await api(`/me/favorites/${props.item.id}`, { method: 'PUT', body: { saved: next } })
    emit('favorite', props.item.id, next)
    showFeedback(next ? '已收藏' : '已取消收藏')
  } catch (error) {
    showFeedback(readableError(error), 'error')
  } finally {
    busy.value = false
  }
}

// 隐藏属于当前用户的浏览偏好，成功后通知父列表移除或更新这张卡片。
async function hide() {
  if (busy.value) return
  busy.value = true
  try {
    await api(`/me/hidden/${props.item.id}`, { method: 'PUT', body: { hidden: true } })
    if (menu.value) menu.value.open = false
    emit('hidden', props.item.id)
    showFeedback('已隐藏该商品，可在「个人中心」恢复')
  } catch (failure) {
    showFeedback(readableError(failure), 'error')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <article class="product-card" :class="{ sold: item.status === 'SOLD' }">
    <div class="product-image">
      <RouterLink class="product-photo-link" :to="detailPath" aria-hidden="true" tabindex="-1">
        <img :src="item.cover" alt="" loading="lazy" width="600" height="450" />
      </RouterLink>
      <span v-if="item.status === 'SOLD'" class="sold-overlay" aria-hidden="true"><span>已售出</span></span>
      <RouterLink v-if="own" to="/mine" class="icon-button favorite" :aria-label="`管理我的发布：${item.title}`">
        <Icon name="edit" />
      </RouterLink>
      <button v-else-if="member && ['AVAILABLE', 'RESERVED', 'SOLD'].includes(item.status)" class="icon-button favorite"
        :class="{ liked: item.favorite }" type="button" :aria-pressed="item.favorite"
        :aria-label="`${item.favorite ? '取消收藏' : '收藏'}：${item.title}`" :disabled="busy" @click="save">
        <Icon :name="item.favorite ? 'favorite' : 'favorite_border'" />
      </button>
    </div>
    <div class="product-body">
      <div class="product-meta">
        <span>{{ item.categoryLabel }}</span>
        <span v-if="item.status !== 'AVAILABLE'" class="product-state">{{ item.statusLabel }}</span>
        <span v-else-if="own" class="product-state">我发布的</span>
      </div>
      <h3><RouterLink :to="detailPath">{{ item.title }}</RouterLink></h3>
      <div class="price-row">
        <strong class="price"><small>¥</small>{{ item.price }}</strong>
        <del v-if="item.originalPrice && item.originalPrice !== item.price">¥{{ item.originalPrice }}</del>
      </div>
      <p class="product-campus" :title="[item.campus, item.pickupPoint].filter(Boolean).join(' · ')">
        <Icon name="location_on" /><span>{{ [item.campus, item.pickupPoint].filter(Boolean).join(' · ') }}</span>
      </p>
      <p class="product-traits" :title="attributes.join(' · ')">{{ attributes.join(' · ') }}</p>
      <div class="seller-line">
        <RouterLink v-if="member && item.sellerProfile" :to="`/members/${item.sellerProfile}`" class="seller-link"
          :aria-label="`查看${item.seller}的主页`">
          <span class="avatar mini-avatar" :data-color="item.avatarColor" aria-hidden="true">{{ item.sellerInitial }}</span>
          <span>{{ item.seller }}</span>
        </RouterLink>
        <template v-else>
          <span class="avatar mini-avatar" :data-color="item.avatarColor" aria-hidden="true">{{ item.sellerInitial }}</span>
          <span>{{ item.seller }}</span>
        </template>
        <span class="published">{{ item.published }}发布</span>
      </div>
      <details v-if="score" class="listing-score">
        <summary><span><Icon name="auto_awesome" />偏好匹配</span><strong>{{ score.total }} 分</strong></summary>
        <dl><div v-for="(value, label) in score.components" :key="label"><dt>{{ label }}</dt><dd>{{ value }}</dd></div></dl>
        <p class="subtle">{{ score.explanation }}</p>
      </details>
    </div>
    <details v-if="member" ref="menu" name="listing-actions" class="card-menu theme-menu"
      @keydown.esc="menu.open = false; menu.querySelector('summary').focus()">
      <summary class="icon-button" :aria-label="`更多操作：${item.title}`"><Icon name="more_horiz" /></summary>
      <div class="theme-list">
        <RouterLink :to="detailPath"><Icon name="open_in_new" />查看详情</RouterLink>
        <RouterLink v-if="item.sellerProfile && !own" :to="`/members/${item.sellerProfile}`"><Icon name="person" />查看卖家主页</RouterLink>
        <button v-if="!own && ['AVAILABLE','RESERVED','SOLD'].includes(item.status)" type="button" :disabled="busy"
          @click="hide"><Icon name="visibility_off" />不感兴趣</button>
        <button type="button" @click="copyListing"><Icon name="content_copy" />复制商品链接</button>
      </div>
    </details>
  </article>
</template>
