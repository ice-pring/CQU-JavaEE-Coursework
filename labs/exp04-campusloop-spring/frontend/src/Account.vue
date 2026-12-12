<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import Icon from './Icon.vue'
import { api, readableError, session } from './api.js'

const request = new AbortController()
const overview = ref(null)
const error = ref('')
const tiles = [
  ['/mine', '我的发布', 'inventory_2', 'listings'],
  ['/orders?status=ongoing', '进行中交易', 'shopping_bag', 'ongoing'],
  ['/favorites', '我的收藏', 'favorite', 'favorites'],
  ['/messages?pane=notices', '未读通知', 'notifications', 'unread'],
]
// 将概览返回的订单任务链接转换为前端详情路由，其余链接直接使用。
function taskRoute(path) {
  const id = path.match(/^\/orders\?id=(\d+)$/)?.[1]
  return id ? '/orders/' + id : path
}

// 概览请求与导航独立，接口暂时失败时依然可以进入各个子页。
onMounted(async () => {
  try {
    const [dashboard, profile] = await Promise.all([
      api('/me/home', { signal: request.signal }), api('/me/profile', { signal: request.signal }),
    ])
    overview.value = { ...dashboard, bio: profile.bio }
  } catch (failure) {
    if (failure.name !== 'AbortError') error.value = readableError(failure)
  }
})
onUnmounted(() => request.abort())
</script>

<template>
  <section class="account-hero">
    <span class="avatar" :data-color="session.account.color">{{ session.account.initial }}</span>
    <div>
      <h1>{{ session.account.name }}的校园小站</h1>
      <p class="product-campus"><Icon name="location_on" />{{ session.account.campus }}
        <span v-if="overview?.bio"> · {{ overview.bio }}</span>
      </p>
      <span v-if="session.account.frozen" class="status-chip">当前暂停新增交易，已有订单可继续履约</span>
    </div>
    <div class="account-actions">
      <RouterLink class="button" to="/settings"><Icon name="edit" />编辑资料</RouterLink>
      <RouterLink class="button" to="/addresses"><Icon name="location_on" />管理地址</RouterLink>
      <RouterLink class="button" to="/hidden"><Icon name="visibility_off" />不感兴趣的商品</RouterLink>
    </div>
  </section>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <div class="account-tiles" aria-label="我的数据">
    <RouterLink v-for="[path, label, icon, key] in tiles" :key="path" class="account-tile" :to="path">
      <span class="notification-icon"><Icon :name="icon" /></span>
      <span><strong v-if="overview">{{ overview[key] }}</strong><small>{{ label }}</small></span>
      <Icon name="chevron_right" />
    </RouterLink>
  </div>
  <div class="account-columns">
    <section class="form-card account-panel">
      <h2>接下来做什么</h2>
      <p v-if="!overview && !error" class="subtle" role="status">正在加载待办…</p>
      <div v-if="overview?.tasks.length" class="account-tasks">
        <RouterLink v-for="(task,index) in overview.tasks" :key="index" :to="taskRoute(task.path)">
          <span><strong>{{ task.label }}</strong><small>{{ task.title }}</small></span>
          <span class="status-chip">{{ task.statusLabel }}</span><Icon name="chevron_right" />
        </RouterLink>
      </div>
      <p v-else-if="overview" class="subtle">目前没有待处理的发布与交接。</p>
      <RouterLink class="button" to="/orders">查看我的交易<Icon name="arrow_forward" /></RouterLink>
    </section>
    <div class="account-side">
      <section class="form-card account-panel">
        <h2>闲置，也有下一站。</h2>
        <p class="subtle">拍清楚商品照片，写明成色、使用痕迹和交易方式。</p>
        <RouterLink v-if="!session.account.frozen" class="button primary" to="/publish"><Icon name="add" />发布一件闲置</RouterLink>
      </section>
      <section class="form-card account-panel">
        <h2>我的交易足迹</h2>
        <p v-if="overview"><strong class="price">{{ overview.completed }}</strong> 笔已完成交易</p>
        <p v-if="overview?.rating.count" class="subtle">收到 {{ overview.rating.count }} 条评价 · 平均 {{ overview.rating.average }} 分</p>
        <p v-else class="subtle">成交后，买家可以在订单里留下评价。</p>
        <RouterLink class="button" :to="'/members/' + session.account.id">查看我的公开主页<Icon name="open_in_new" /></RouterLink>
      </section>
    </div>
  </div>
</template>

