<script setup>
/**
 * CQU Pulse 品牌脉冲矢量徽标（BrandMark）：底色绑定 `var(--accent)`，随皮肤与主题自动适配。
 */

defineProps({
  size: { type: Number, default: 28 },
})
</script>

<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 36 36"
    fill="none"
    xmlns="http://www.w3.org/2000/svg"
    aria-hidden="true"
    class="brand-mark"
  >
    <rect x="2" y="2" width="32" height="32" rx="9" fill="var(--accent)" />
    <path
      d="M7.5 19.5H12.2L14.8 11.5L18.5 24.5L21.4 16.2L23.5 19.5H28.5"
      stroke="#FFFFFF"
      stroke-width="2.4"
      stroke-linecap="round"
      stroke-linejoin="round"
    />
    <circle cx="27.5" cy="10.5" r="2.2" fill="#FFFFFF" fill-opacity="0.88" />
  </svg>
</template>

<style scoped>
/* 在 Flex 导航栏中禁止被挤压变形 */
.brand-mark {
  display: block;
  flex-shrink: 0;
}
</style>
