import { reactive } from 'vue'

export const session = reactive({ account: null, token: '', header: '', demo: false })

export class ApiError extends Error {
  constructor(status, { message, code, field, traceId }, uncertain = false) {
    super(message || '服务暂时无法完成请求，请稍后重试。')
    this.status = status
    this.code = code
    this.field = field
    this.traceId = traceId
    this.uncertain = uncertain || code === 'RESULT_UNKNOWN'
  }
}

// 统一管理请求超时、会话失效和业务错误，调用页面可保留各自输入。
export async function api(path, { method = 'GET', body, signal, keepalive = false, csv = false } = {}) {
  const headers = { Accept: 'application/json' }
  let payload = body
  if (method !== 'GET' && session.header) headers[session.header] = session.token
  const upload = body instanceof FormData
  if (body && !upload) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }
  // 页面主动取消和超时使用同一个请求控制器；取消分支优先保留调用方的退出语义。
  const controller = new AbortController()
  const abort = () => controller.abort()
  if (signal?.aborted) abort()
  else signal?.addEventListener('abort', abort, { once: true })
  let timedOut = false
  const timeout = setTimeout(() => {
    timedOut = true
    abort()
  }, upload || csv ? 60000 : 15000)
  // 导出通过POST发送勾选条件，业务上仍是一次只读查询。
  const writes = method !== 'GET' && method !== 'HEAD' && !csv
  let response
  try {
    response = await fetch(`/api${path}`, { method, headers, body: payload, signal: controller.signal, keepalive })
    if (response.status === 401 || (path === '/session' && response.status === 403)) session.account = null
    if (response.status === 204) return null
    const content = response.headers.get('content-type') ?? ''
    if (csv && response.ok && content.startsWith('text/csv')) return await response.blob()

    const traceId = response.headers.get('X-Request-Id')
    const data = content.includes('json') ? await response.json() : undefined
    if (response.ok && data !== undefined && !csv) return data
    if (!response.ok && typeof data?.code === 'string') {
      if (data.code === 'CSRF_INVALID' && path !== '/session') {
        // 更新会话令牌，原提交仍由用户决定是否重试。
        await readSession().catch(() => {})
      }
      throw new ApiError(response.status, { ...data, traceId: data.traceId || traceId },
        writes && response.status >= 500 && data.code !== 'TEMPORARY_FAILURE')
    }
    throw badResponse(response, writes)
  } catch (error) {
    if (signal?.aborted || error instanceof ApiError) throw error
    if (timedOut) throw new ApiError(0, { code: 'TIMEOUT', message: '请求等待超时，请稍后重试。' }, writes)
    if (response) throw badResponse(response, writes)
    if (error instanceof TypeError) {
      throw new ApiError(0, { code: 'CONNECTION_FAILED', message: '暂时无法连接CampusLoop，请检查网络。' }, writes)
    }
    throw error
  } finally {
    clearTimeout(timeout)
    signal?.removeEventListener('abort', abort)
  }
}

function badResponse(response, writes) {
  // 代理错误页或损坏的JSON统一转为可读提示。写入遇到网关错误时，提交状态仍需核对。
  const unavailable = response.status >= 500
  return new ApiError(response.status, {
    code: 'INVALID_RESPONSE',
    message: unavailable ? '服务暂时不可用，请稍后重试。' : '服务响应异常，请稍后重试。',
    traceId: response.headers.get('X-Request-Id'),
  }, writes && (response.ok || unavailable || response.status === 408))
}

export async function readSession() {
  const next = await api('/session')
  session.account = next.account
  session.token = next.csrfToken
  session.header = next.csrfHeader
  session.demo = next.demo
}

export async function signIn(values) {
  await api('/auth/login', { method: 'POST', body: values })
  // 登录轮换会话，用新会话更新身份和表单凭据。
  await readSession()
}

export async function signOut() {
  await api('/auth/logout', { method: 'POST' })
  session.account = null
  await readSession()
}

export function accountHome() {
  return { MEMBER: '/market', REVIEWER: '/review', ADMIN: '/admin' }[session.account?.kind] ?? '/login'
}

export function readableError(error) {
  if (!(error instanceof ApiError)) return '操作暂时无法完成，请稍后重试。'
  const message = error.uncertain && error.code !== 'RESULT_UNKNOWN'
    ? '暂时无法确认提交结果，请先查看最新记录。' : error.message
  return error.status >= 500 && error.traceId ? `${message} 请求编号 ${error.traceId}` : message
}
