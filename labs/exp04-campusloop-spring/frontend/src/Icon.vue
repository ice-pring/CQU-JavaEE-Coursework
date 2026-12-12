<script setup>
defineProps({ name: { type: String, required: true } })

// 标准图标和已有的像素图标都引用本地 SVG，像素主题可回退到标准图标。
const pixelIcons = new Set([
  'account_circle', 'add', 'arrow_forward', 'auto_awesome', 'check', 'chevron_left', 'desktop_windows',
  'favorite', 'favorite_border', 'forum', 'help_outline', 'inventory_2', 'light_mode', 'dark_mode',
  'more_horiz', 'palette', 'search', 'shopping_bag', 'storefront',
])
</script>

<template>
  <svg class="icon" :class="{ 'has-pixel': pixelIcons.has(name) }" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
    <use class="base-icon" :href="`/assets/icons/symbols.svg#${name}`" width="24" height="24" />
    <use v-if="pixelIcons.has(name)" class="pixel-icon" :href="`/assets/icons/pixel.svg#${name}`" width="24" height="24" />
  </svg>
</template>
