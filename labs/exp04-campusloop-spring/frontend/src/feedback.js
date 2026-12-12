import { readonly, shallowRef } from 'vue'

const current = shallowRef(null)
let timeout
export const feedback = readonly(current)

// 新反馈替换上一条并重置消失计时，错误提示留出更长的阅读时间。
export function showFeedback(message, type = 'success') {
  clearTimeout(timeout)
  current.value = { message, type }
  timeout = setTimeout(() => { current.value = null }, type === 'error' ? 5600 : 3200)
}
