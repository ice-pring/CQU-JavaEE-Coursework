export function requestKey() {
  // 手机通过局域网HTTP访问时，仍能生成用于重试的随机凭据。
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  return Array.from(bytes, (byte) => byte.toString(16).padStart(2, '0')).join('')
}
