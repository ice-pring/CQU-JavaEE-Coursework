<script setup>
/** CQU Pulse 应用根外壳：承载路由视图（out-in 过渡防布局抖动）与全局常驻浮层（Ctrl+K / ?）。 */
import CommandPalette from './CommandPalette.vue'
import ShortcutHelpModal from './ShortcutHelpModal.vue'
</script>

<template>
  <router-view v-slot="{ Component }">
    <transition name="page-fade" mode="out-in">
      <component :is="Component" />
    </transition>
  </router-view>

  <CommandPalette />
  <ShortcutHelpModal />
</template>
