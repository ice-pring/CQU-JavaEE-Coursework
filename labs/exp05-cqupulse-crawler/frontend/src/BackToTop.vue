<script setup>
/**
 * 悬浮“回到顶部”快捷组件（BackToTop）：纵向滚动超过 420px 时浮现。
 * 组件卸载时移除窗口滚动监听，避免保留无用回调。
 */
import { ref, onMounted, onUnmounted } from 'vue'

const show = ref(false)

function onScroll() {
  show.value = window.scrollY > 420
}

function goTop() {
  window.scrollTo({ top: 0, behavior: 'smooth' })
}

onMounted(() => window.addEventListener('scroll', onScroll, { passive: true }))
onUnmounted(() => window.removeEventListener('scroll', onScroll))
</script>

<template>
  <!-- .no-print 确保打印文章时不输出 -->
  <transition name="btt-fade">
    <button v-if="show" class="btt-btn no-print mono" @click="goTop" title="回到顶部" aria-label="回到页面顶部">
      ↑ 顶部
    </button>
  </transition>
</template>

<style scoped>
/* 悬浮定位、交互态与显隐过渡 */
.btt-btn {
  position: fixed;
  right: 22px;
  bottom: 24px;
  z-index: 45;
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  padding: 8px 14px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.14);
  transition: transform 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}
.btt-btn:hover {
  transform: translateY(-2px);
  border-color: var(--accent);
  color: var(--accent);
}

.btt-fade-enter-active, .btt-fade-leave-active { transition: opacity 0.16s ease, transform 0.16s ease; }
.btt-fade-enter-from, .btt-fade-leave-to { opacity: 0; transform: translateY(8px); }
</style>
