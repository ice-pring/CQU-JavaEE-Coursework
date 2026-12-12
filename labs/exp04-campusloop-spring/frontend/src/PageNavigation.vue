<script setup>
import { computed, ref, watch } from 'vue'
import PageSizeSelect from './PageSizeSelect.vue'

const props = defineProps({
  page: { type: Number, required: true },
  pages: { type: Number, required: true },
  pageSize: { type: Number, required: true },
  busy: Boolean,
})
const emit = defineEmits(['go', 'resize'])
const target = ref(props.page)
// 只允许跳转到实际存在的整数页，筛选结果变化后同步当前页。
const valid = computed(() => Number.isInteger(target.value) && target.value >= 1 && target.value <= props.pages)
// 页数或当前页变化时丢弃输入中的旧目标，避免筛选后提交已不存在的页码。
watch([() => props.page, () => props.pages], () => { target.value = props.page })

function jump() {
  if (valid.value && target.value !== props.page) emit('go', target.value)
}
</script>

<template>
  <nav class="list-pagination" aria-label="列表分页">
    <div class="list-page-turn">
      <button class="button" type="button" :disabled="busy || page <= 1" @click="emit('go', page - 1)">上一页</button>
      <span class="list-page-count" aria-live="polite">{{ page }} / {{ pages }}</span>
      <button class="button" type="button" :disabled="busy || page >= pages" @click="emit('go', page + 1)">下一页</button>
    </div>
    <form class="list-page-jump" @submit.prevent="jump">
      <input v-model.number="target" type="number" inputmode="numeric" aria-label="跳转页码"
        min="1" :max="pages" step="1" required :disabled="busy || pages <= 1" />
      <button class="button" type="submit" :disabled="busy || !valid || target === page">跳转</button>
    </form>
    <PageSizeSelect :value="pageSize" @change="emit('resize', $event)" />
  </nav>
</template>
