<script setup>
import { computed, onMounted, onUnmounted, ref, useId, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'

const route = useRoute()
const router = useRouter()
const emit = defineEmits(['activate'])
const input = ref()
const keyword = ref('')
const expanded = ref(false)
const active = ref(-1)
const listId = useId()
const shortcut = /^(mac|iphone|ipad)/i.test(navigator.userAgentData?.platform || navigator.platform)
  ? '⌘ K' : 'Ctrl K'
const commonTerms = [
  ['耳机', '蓝牙耳机', 'headphones'],
  ['台灯', '桌面台灯', 'desk lamp'],
  ['键盘', '机械键盘', 'keyboard'],
  ['相机', '照相机', '微单', 'camera'],
  ['自行车', '单车', 'bike', 'bicycle'],
  ['双肩包', '书包', 'backpack'],
  ['笔记本电脑', '手提电脑', 'laptop'],
  ['手机', '移动电话', 'smartphone'],
  ['充电宝', '移动电源', 'power bank'],
  ['显示器', 'monitor'],
  ['课本', '教材', '教科书'],
  ['羽毛球拍', '球拍'],
]
// 候选在本地统一全半角和英文字母大小写，真正的检索由集市接口执行。
const normalized = computed(() => keyword.value.trim().normalize('NFKC').toLowerCase())
const suggestions = computed(() => {
  const query = normalized.value
  return commonTerms.filter(terms => !query || terms.some(term => term.includes(query)))
    .slice(0, 6).map(([term]) => term)
})
const show = computed(() => expanded.value && suggestions.value.length > 0)
const optionId = (index) => `${listId}-${index}`

function close() {
  expanded.value = false
  active.value = -1
}
watch(() => route.query.q, (q) => { keyword.value = typeof q === 'string' ? q : '' }, { immediate: true })
watch(() => route.fullPath, close)
watch(keyword, () => { active.value = -1 })

function search(term) {
  keyword.value = term
  close()
  // 集市内搜索沿用当前筛选条件，新关键词从第一页开始。
  const query = route.path === '/market' ? { ...route.query } : {}
  delete query.page
  query.q = term.trim() || undefined
  router.push({ path: '/market', query })
}
// 有候选时用方向键展开并选中候选，中文输入法组合期间保留原按键行为。
function choose(event) {
  if (event.isComposing || event.keyCode === 229) return
  if (event.key === 'Escape' && expanded.value) {
    event.preventDefault()
    close()
  } else if (['ArrowDown', 'ArrowUp'].includes(event.key) && suggestions.value.length) {
    event.preventDefault()
    expanded.value = true
    const last = suggestions.value.length - 1
    if (event.key === 'ArrowDown') active.value = active.value === last ? -1 : active.value + 1
    else active.value = active.value < 0 ? last : active.value - 1
  } else if (event.key === 'Enter' && show.value && active.value >= 0) {
    event.preventDefault()
    search(suggestions.value[active.value])
  }
}
function focusSearch(event) {
  if (
    event.key.toLowerCase() !== 'k' || event.ctrlKey === event.metaKey ||
    event.altKey || event.shiftKey || event.isComposing || document.querySelector('dialog:modal')
  ) return
  event.preventDefault()
  emit('activate')
  input.value.focus({ preventScroll: true })
  input.value.select()
  expanded.value = true
}
onMounted(() => window.addEventListener('keydown', focusSearch, true))
onUnmounted(() => window.removeEventListener('keydown', focusSearch, true))
</script>

<template>
  <div class="top-search">
    <form class="search" role="search" @submit.prevent="search(keyword)">
      <Icon name="search" />
      <input ref="input" v-model="keyword" type="search" role="combobox" maxlength="80" autocomplete="off"
        aria-label="搜索校园闲置" aria-autocomplete="list" aria-keyshortcuts="Control+K Meta+K"
        :aria-expanded="show" :aria-controls="show ? listId : undefined"
        :aria-activedescendant="show && active >= 0 ? optionId(active) : undefined"
        placeholder="搜索你想接过的好物" @focus="expanded = true" @click="expanded = true"
        @input="expanded = true" @blur="close" @keydown="choose" />
      <kbd class="search-shortcut" v-if="!keyword" aria-hidden="true">{{ shortcut }}</kbd>
      <button type="submit" aria-label="搜索"><Icon name="arrow_forward" /></button>
    </form>
    <div v-if="show" class="search-suggestions">
      <p>{{ normalized ? '搜索建议' : '常见搜索' }}</p>
      <ul :id="listId" role="listbox" :aria-label="normalized ? '搜索建议' : '常见搜索'">
        <li v-for="(term, index) in suggestions" :id="optionId(index)" :key="term" role="option"
          :aria-selected="index === active" @pointerdown.prevent @click="search(term)">
          <Icon name="search" />{{ term }}
        </li>
      </ul>
    </div>
  </div>
</template>
