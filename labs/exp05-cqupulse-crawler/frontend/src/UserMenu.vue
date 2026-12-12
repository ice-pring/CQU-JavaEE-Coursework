<script setup>
/**
 * 用户身份与 RBAC 权限导航菜单（UserMenu）：展示登录态与未读提醒角标，支持 `compact` 全宽布局。
 * 仅对 `ADMIN` 角色渲染爬虫控制台入口（后端 `/api/admin/**` 仍有 Spring Security 强鉴权兜底）。
 */
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { authState, fetchSession } from './api.js'

defineProps({
  compact: { type: Boolean, default: false },
})

const router = useRouter()

// 仅在全局会话尚未初始化时拉取一次，避免多处挂载重复请求
onMounted(() => {
  if (!authState.loaded) {
    fetchSession().catch(() => {})
  }
})
</script>

<template>
  <div class="user-menu" :class="{ 'is-compact': compact }">
    <template v-if="authState.authenticated">
      <button class="btn btn-secondary" @click="router.push('/me')">
        <span>{{ authState.displayName || authState.username }}</span>
        <span v-if="authState.unreadAlerts > 0" class="alert-badge mono">{{ authState.unreadAlerts }}</span>
      </button>
      <button v-if="authState.role === 'ADMIN'" class="btn btn-primary" @click="router.push('/admin')">
        爬虫控制台
      </button>
    </template>
    <template v-else>
      <button class="btn btn-primary" @click="router.push('/me')">登录 / 注册</button>
    </template>
  </div>
</template>

<style scoped>
/* 菜单容器及紧凑模式全宽布局 */
.user-menu {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.user-menu.is-compact {
  display: grid;
  width: 100%;
}
.user-menu.is-compact .btn {
  width: 100%;
}

/* 订阅雷达未读提醒计数徽标 */
.alert-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--accent);
  color: #fff;
  font-size: 11px;
  font-weight: 700;
}
</style>
