<script setup>
import { computed, ref, watch } from 'vue'
import { api } from './api.js'

const props = defineProps({ status: Object, account: Number })
const latest = ref()
// 页面隐藏时跳过轮询；账号切换或组件卸载时取消请求并清理计时器。
watch(() => props.account, (account, previous, cleanup) => {
  latest.value = undefined
  if (!account) return
  const request = new AbortController()
  let loading = false
  async function refresh() {
    if (document.hidden || loading) return
    loading = true
    try {
      const status = await api(`/members/${account}/presence`, { signal: request.signal })
      if (!request.signal.aborted) latest.value = status
    } catch {
      // 临时断线时沿用正文提供的状态，下一次刷新仍可恢复。
    } finally {
      loading = false
    }
  }
  refresh()
  const timer = setInterval(refresh, 5000)
  document.addEventListener('visibilitychange', refresh)
  cleanup(() => {
    request.abort()
    clearInterval(timer)
    document.removeEventListener('visibilitychange', refresh)
  })
}, { immediate: true })

const current = computed(() => latest.value ?? props.status)
const label = computed(() => {
  if (current.value?.online) return '在线'
  const minutes = current.value?.minutesAgo
  if (minutes == null) return ''
  if (minutes < 1) return '刚刚来过'
  if (minutes < 60) return `${minutes}分钟前来过`
  if (minutes < 1440) return `${Math.floor(minutes / 60)}小时前来过`
  return `${Math.floor(minutes / 1440)}天前来过`
})
</script>

<template>
  <span v-if="label" class="presence-badge" :class="{ online: current.online }">{{ label }}</span>
</template>
