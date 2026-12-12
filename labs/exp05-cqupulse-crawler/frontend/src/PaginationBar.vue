<script setup>
/**
 * 通用新闻列表分页导航栏（PaginationBar）。
 * 采用 `v-model:page` / `v-model:size` 纯受控双向绑定，提供条数切换、滑动窗口页码与步进跳页。
 */
import { ref, computed, watch } from 'vue'

const props = defineProps({
  /** 当前页码（1-based） */
  page: { type: Number, required: true },
  size: { type: Number, required: true },
  total: { type: Number, required: true },
  totalPages: { type: Number, required: true },
  /** 每页条数下拉可选项 */
  options: { type: Array, default: () => [10, 15, 25] },
})

const emit = defineEmits(['update:page', 'update:size'])

const jumpInput = ref(String(props.page))

// 父组件切换筛选条件或外部翻页时，同步刷新跳页输入框
watch(() => props.page, (p) => {
  jumpInput.value = String(p)
})

// 当前页记录区间文案（无数据时返回“共 0 条”）
const rangeText = computed(() => {
  if (props.total <= 0) return '共 0 条'
  const start = (props.page - 1) * props.size + 1
  const end = Math.min(props.total, props.page * props.size)
  return `显示第 ${start}–${end} 条 / 共 ${props.total} 条`
})

/**
 * 滑动窗口省略号页码：≤7 页全量展示；
 * 超过 7 页时固定首尾页并围绕当前页展开 [cur-1, cur+1]（靠近首尾补齐至 4 页），断裂处插 `…`。
 */
const visiblePages = computed(() => {
  const tp = Math.max(1, props.totalPages)
  const cur = props.page
  if (tp <= 7) {
    return Array.from({ length: tp }, (_, i) => i + 1)
  }
  const pages = [1]
  let left = Math.max(2, cur - 1)
  let right = Math.min(tp - 1, cur + 1)
  if (cur <= 3) right = 4
  if (cur >= tp - 2) left = tp - 3
  if (left > 2) pages.push('…')
  for (let p = left; p <= right; p++) pages.push(p)
  if (right < tp - 1) pages.push('…')
  pages.push(tp)
  return pages
})

// 取整并钳制在 [1, totalPages]，页码无变化时不重复派发事件
function goTo(target) {
  const safe = Math.max(1, Math.min(Math.max(1, props.totalPages), Math.trunc(Number(target) || 1)))
  jumpInput.value = String(safe)
  if (safe !== props.page) {
    emit('update:page', safe)
  }
}

function submitJump() {
  goTo(jumpInput.value)
}

// 基于输入框当前值步进并钳制在合法页码区间
function stepJump(delta) {
  const cur = Math.trunc(Number(jumpInput.value) || props.page)
  const next = Math.max(1, Math.min(Math.max(1, props.totalPages), cur + delta))
  jumpInput.value = String(next)
  goTo(next)
}

function onSizeChange(ev) {
  emit('update:size', Number(ev.target.value))
}
</script>

<template>
  <nav v-if="total > 0" class="pg-bar" aria-label="新闻列表分页导航">
    <!-- 左侧区：每页条数选择器与当前记录区间提示 -->
    <div class="pg-left">
      <label class="pg-size-label">
        <span>每页</span>
        <select :value="size" @change="onSizeChange" class="pg-select mono" aria-label="每页显示条数">
          <option v-for="opt in options" :key="opt" :value="opt">{{ opt }} 条</option>
        </select>
      </label>
      <span class="pg-range mono">{{ rangeText }}</span>
    </div>

    <!-- 中部区：首页 / 上一页 / 滑动窗口页码 / 下一页 / 末页 -->
    <div class="pg-center">
      <button class="pg-btn" :disabled="page <= 1" @click="goTo(1)" title="首页">«</button>
      <button class="pg-btn" :disabled="page <= 1" @click="goTo(page - 1)">上一页</button>

      <template v-for="(item, idx) in visiblePages" :key="'p-' + idx + '-' + item">
        <span v-if="item === '…'" class="pg-dots mono">…</span>
        <button
          v-else
          class="pg-btn pg-num mono"
          :class="{ active: item === page }"
          @click="goTo(item)"
        >
          {{ item }}
        </button>
      </template>

      <button class="pg-btn" :disabled="page >= totalPages" @click="goTo(page + 1)">下一页</button>
      <button class="pg-btn" :disabled="page >= totalPages" @click="goTo(totalPages)" title="末页">»</button>
    </div>

    <!-- 右侧区：带加减步进器的手动跳页表单 -->
    <form class="pg-jump" @submit.prevent="submitJump">
      <span class="pg-jump-label">跳至</span>
      <div class="pg-stepper">
        <button type="button" class="pg-step-btn" :disabled="page <= 1" @click="stepJump(-1)" title="减一页">−</button>
        <input
          v-model="jumpInput"
          type="number"
          :min="1"
          :max="totalPages"
          class="pg-input mono"
          aria-label="输入目标页码"
        />
        <button type="button" class="pg-step-btn" :disabled="page >= totalPages" @click="stepJump(1)" title="加一页">+</button>
      </div>
      <span class="pg-jump-label mono">/ {{ totalPages }} 页</span>
      <button type="submit" class="pg-btn pg-go">跳转</button>
    </form>
  </nav>
</template>

<style scoped>
/* 分页栏整体三段式 Flex 布局 */
.pg-bar {
  max-width: 1280px;
  margin: 12px auto 0;
  padding: 16px 20px 32px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  border-top: 1px solid var(--border);
}

.pg-left, .pg-center, .pg-jump {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

/* 左侧每页条数与范围文案 */
.pg-size-label, .pg-jump-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--muted);
}

.pg-range {
  font-size: 12px;
  color: var(--muted);
}

.pg-select {
  padding: 5px 8px;
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  border-radius: var(--radius);
  font-size: 12.5px;
  cursor: pointer;
}

/* 页码按钮、禁用态与当前页高亮 */
.pg-btn {
  border: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  padding: 5px 9px;
  border-radius: var(--radius);
  font-size: 12px;
  font-weight: 500;
  min-width: 30px;
  transition: all 0.14s ease;
}

.pg-btn:hover:not(:disabled) {
  border-color: var(--accent);
  color: var(--accent);
}

.pg-btn:disabled {
  opacity: 0.42;
  cursor: not-allowed;
}

.pg-num.active {
  background: var(--accent);
  border-color: var(--accent);
  color: #fff;
}

.pg-num.active:hover {
  color: #fff;
}

.pg-dots {
  font-size: 12px;
  color: var(--muted);
  padding: 0 4px;
}

/* 右侧步进器与数字输入框（隐藏原生上下微调箭头） */
.pg-stepper {
  display: inline-flex;
  align-items: stretch;
  border: 1px solid var(--border);
  border-radius: var(--radius);
  overflow: hidden;
  background: var(--surface);
}

.pg-step-btn {
  border: none;
  background: var(--surface-alt);
  color: var(--text);
  width: 26px;
  font-size: 14px;
  font-weight: 600;
  display: grid;
  place-items: center;
}

.pg-step-btn:hover:not(:disabled) {
  background: var(--accent-bg);
  color: var(--accent-text);
}

.pg-step-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.pg-input {
  width: 48px;
  border: none;
  border-left: 1px solid var(--border);
  border-right: 1px solid var(--border);
  background: var(--surface);
  color: var(--text);
  text-align: center;
  font-size: 12.5px;
  padding: 4px 2px;
  outline: none;
  -moz-appearance: textfield;
}

.pg-input::-webkit-outer-spin-button,
.pg-input::-webkit-inner-spin-button {
  -webkit-appearance: none;
  margin: 0;
}

.pg-go {
  background: var(--accent-bg);
  border-color: transparent;
  color: var(--accent-text);
}

.pg-go:hover {
  background: var(--accent);
  color: #fff !important;
}

/* 移动端窄屏居中折行适配 */
@media (max-width: 768px) {
  .pg-bar {
    padding: 16px 14px 28px;
    justify-content: center;
  }
}
</style>
