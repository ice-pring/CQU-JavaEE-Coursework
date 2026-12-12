<script setup>
/**
 * 排版皮肤与深浅色模式切换器（StyleSwitcher）：联动 `uiPrefs` 并透传 `$event` 触发点击原点 View Transition 扩散动画。
 */
import { uiPrefs, setSkin, setMode } from './api.js'

const skins = [
  { id: 'editorial', label: '报刊版' },
  { id: 'modern', label: '卡片版' },
  { id: 'compact', label: '情报版' },
]

const modes = [
  { id: 'light', label: '☀ 浅色', title: '浅色模式' },
  { id: 'dark', label: '☾ 深色', title: '深色模式' },
  { id: 'system', label: '◐ 自动', title: '跟随系统深浅色' },
]
</script>

<template>
  <!-- vt-switcher 在 View Transition 期间保持自身不闪烁 -->
  <div class="skin-switcher vt-switcher" role="group" aria-label="主页视觉风格与深浅色切换">
    <button
      v-for="s in skins"
      :key="s.id"
      :class="{ active: uiPrefs.skin === s.id }"
      @click="setSkin(s.id, $event)"
    >
      {{ s.label }}
    </button>
    <span class="sep"></span>
    <button
      v-for="m in modes"
      :key="m.id"
      :class="{ active: uiPrefs.mode === m.id }"
      :title="m.title"
      @click="setMode(m.id, $event)"
    >
      {{ m.label }}
    </button>
  </div>
</template>
