<script setup>
/**
 * 全局键盘快捷键指南弹窗，按下 `?` 或收到 `cqupulse:open-shortcuts` 事件时显示。
 */
import { ref, onMounted, onUnmounted } from 'vue'

const open = ref(false)

const shortcuts = [
  { keys: ['Ctrl', 'K'], desc: '在任意页面打开全局命令与即时快搜面板（Mac 为 ⌘K）' },
  { keys: ['/'], desc: '在新闻主页快速聚焦站内搜索框并展开即时联想' },
  { keys: ['←', '→'], desc: '在阅读器切换上一篇 / 下一篇，或在多图画廊灯箱中切换大图' },
  { keys: ['F'], desc: '在文章阅读器中一键进入 / 退出无干扰专注模式' },
  { keys: ['B'], desc: '在文章阅读器中一键收藏 / 取消收藏当前新闻' },
  { keys: ['[', ']'], desc: '在文章阅读器中快速缩小 / 放大正文字号' },
  { keys: ['Esc'], desc: '关闭命令面板、阅读设置弹窗、画廊灯箱或退出专注模式' },
  { keys: ['?'], desc: '打开 / 关闭本快捷键指南' },
]

// 屏蔽表单控件中的 ? 热键，避免干扰文本或选项输入
function onKeydown(ev) {
  const tag = ev.target?.tagName
  const typing = tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT'
  if (!typing && ev.key === '?' && !ev.ctrlKey && !ev.metaKey) {
    ev.preventDefault()
    open.value = !open.value
  } else if (ev.key === 'Escape' && open.value) {
    open.value = false
  }
}

function onCustomOpen() {
  open.value = true
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('cqupulse:open-shortcuts', onCustomOpen)
})

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('cqupulse:open-shortcuts', onCustomOpen)
})
</script>

<template>
  <!-- 传送至 body 顶层，避免受局部 overflow / transform 堆叠上下文裁剪 -->
  <teleport to="body">
    <transition name="sc-fade">
      <div v-if="open" class="sc-backdrop" role="dialog" aria-modal="true" aria-label="CQU Pulse 键盘快捷键指南" @click.self="open = false">
        <div class="sc-card">
          <div class="sc-head">
            <strong class="title-font">键盘快捷键指南</strong>
            <button class="sc-close mono" @click="open = false">ESC</button>
          </div>
          <div class="sc-list">
            <div v-for="(item, idx) in shortcuts" :key="idx" class="sc-row">
              <span class="sc-desc">{{ item.desc }}</span>
              <span class="sc-keys">
                <kbd v-for="k in item.keys" :key="k" class="mono">{{ k }}</kbd>
              </span>
            </div>
          </div>
          <div class="sc-tip">提示：在文章阅读页选中任意正文段落，可唤出「划词摘录到笔记」浮层。</div>
        </div>
      </div>
    </transition>
  </teleport>
</template>

<style scoped>
/* 遮罩背景与居中弹窗卡片 */
.sc-backdrop {
  position: fixed;
  inset: 0;
  z-index: 125;
  background: rgba(10, 15, 24, 0.54);
  backdrop-filter: blur(4px);
  display: grid;
  place-items: center;
  padding: 16px;
}
.sc-card {
  width: min(520px, 100%);
  background: var(--surface);
  color: var(--text);
  border: 1px solid var(--border);
  border-radius: 14px;
  padding: 20px 22px;
  box-shadow: 0 22px 56px rgba(0, 0, 0, 0.28);
  display: grid;
  gap: 14px;
}

/* 头部标题栏与关闭按钮 */
.sc-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--border);
  font-size: 16px;
}
.sc-close {
  border: 1px solid var(--border);
  background: var(--surface-alt);
  color: var(--muted);
  border-radius: 6px;
  padding: 2px 8px;
  font-size: 11px;
}

/* 快捷键条目与键帽外观 */
.sc-list {
  display: grid;
  gap: 10px;
}
.sc-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  font-size: 13px;
}
.sc-desc {
  color: var(--text);
  line-height: 1.45;
}
.sc-keys {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}
.sc-keys kbd {
  background: var(--surface-alt);
  border: 1px solid var(--border);
  border-bottom-width: 2px;
  border-radius: 6px;
  padding: 2px 7px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--text);
}

/* 底部补充提示与过渡动画 */
.sc-tip {
  font-size: 12px;
  color: var(--muted);
  padding-top: 10px;
  border-top: 1px dotted var(--border);
}
.sc-fade-enter-active, .sc-fade-leave-active { transition: opacity 0.14s ease; }
.sc-fade-enter-from, .sc-fade-leave-to { opacity: 0; }
</style>
