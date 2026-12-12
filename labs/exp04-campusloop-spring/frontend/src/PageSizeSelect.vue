<script setup>
import { pageSizes } from './list-pagination.js'

// 这里只通知每页条数变化，父列表负责重置页码和同步路由。
defineProps({ value: { type: Number, required: true } })
const emit = defineEmits(['change'])
</script>

<template>
  <label class="list-page-size">
    <span>每页</span>
    <select :value="value" aria-label="每页条数" @change="emit('change', Number($event.target.value))">
      <option v-for="size in pageSizes" :key="size" :value="size">{{ size }} 条</option>
    </select>
  </label>
</template>
