import { onScopeDispose, ref } from 'vue'

export const liveConnected = ref(false)
const listeners = new Set()
const changes = new Set()
let source
let timer

function signal(kind) {
  // 一个业务动作可能连带多个信号，合并同一批次后再让各页面刷新。
  changes.add(kind)
  if (timer) return
  timer = setTimeout(() => {
    timer = undefined
    const batch = new Set(changes)
    changes.clear()
    listeners.forEach((listener) => listener(batch))
  }, 60)
}

export function connectLive(account) {
  source?.close()
  source = undefined
  liveConnected.value = false
  clearTimeout(timer)
  timer = undefined
  changes.clear()
  if (!account || !window.EventSource) return
  const connection = new EventSource('/api/me/events')
  source = connection
  connection.onopen = () => {
    if (source !== connection) return
    liveConnected.value = true
    // 连接只传刷新提示，断线期间的数据从原接口按游标补齐。
    signal('sync')
  }
  connection.onmessage = ({ data }) => {
    if (source === connection && ['conversation', 'order', 'inbox'].includes(data)) signal(data)
  }
  connection.onerror = () => {
    if (source === connection) liveConnected.value = false
  }
}

export function useLiveUpdates(callback) {
  listeners.add(callback)
  onScopeDispose(() => listeners.delete(callback))
}
