<script setup>
import { onMounted, onUnmounted, ref } from 'vue'
import { api } from './api.js'

const online = ref(null)
const request = new AbortController()
let loading = false
let timer

// 页面隐藏或已有请求在途时跳过查询，失败时收起人数以免把旧值显示为当前值。
async function refresh() {
  if (document.hidden || loading) return
  loading = true
  try {
    const { total } = await api('/market/presence', { signal: request.signal })
    if (!request.signal.aborted) online.value = total
  } catch {
    if (!request.signal.aborted) online.value = null
  } finally {
    loading = false
  }
}

// 用组件生命周期管理定时更新和可见性监听，离开集市后停止查询。
onMounted(() => {
  refresh()
  timer = setInterval(refresh, 5000)
  document.addEventListener('visibilitychange', refresh)
})
onUnmounted(() => {
  request.abort()
  clearInterval(timer)
  document.removeEventListener('visibilitychange', refresh)
})
</script>

<template>
  <p class="market-presence">
    <span class="market-presence-dot" :class="{ ready: online !== null }" aria-hidden="true"></span>
    <span>在线人数 <strong>{{ online ?? '—' }}</strong></span>
  </p>
</template>
