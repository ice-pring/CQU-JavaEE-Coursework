<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import Icon from './Icon.vue'
import { api, readableError } from './api.js'

const props = defineProps({
  orderId: { type: Number, required: true },
  buyer: Boolean,
  busy: Boolean,
  error: String,
})
const emit = defineEmits(['verify'])
const active = ref(null)
const image = ref('')
const codeError = ref('')
const remaining = ref(0)
const entry = ref('')
const video = ref()
const scanning = ref(false)
const loading = ref(false)
const handoff = ref()
const cameraAvailable = !!navigator.mediaDevices?.getUserMedia
const countdown = computed(
  () => `${Math.floor(remaining.value / 60)}:${String(remaining.value % 60).padStart(2, '0')}`,
)
let deadline = 0
let timer
let cameraStream
let frameTimer
const canvas = document.createElement('canvas')
const pixels = canvas.getContext('2d', { willReadFrequently: true })
let scanGeneration = 0
let mounted = true

function updateCountdown() {
  remaining.value = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
}

async function show(mode, replace = false) {
  if (loading.value) return
  loading.value = true
  codeError.value = ''
  try {
    const view = await api(`/orders/${props.orderId}/pickup-code`, {
      method: 'POST',
      body: { mode, replace },
    })
    const { default: qr } = await import('qrcode')
    // 短负载和整数像素模块让手机取景时的边缘更清楚，四个模块留白供识别器定位。
    const nextImage = await qr.toDataURL(`CLP:${props.orderId}:${view.code}`, {
      scale: 9,
      margin: 4,
      errorCorrectionLevel: 'M',
    })
    if (!mounted) return
    deadline = view.expiresAt
      ? Date.now() + (Date.parse(view.expiresAt) - Date.parse(view.serverTime))
      : 0
    updateCountdown()
    image.value = nextImage
    active.value = view
  } catch (failure) {
    if (mounted) codeError.value = readableError(failure)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  if (!props.buyer) return
  timer = setInterval(() => {
    if (!handoff.value?.open) return
    updateCountdown()
    if (active.value?.mode === 'DYNAMIC' && remaining.value === 0 && !codeError.value && !document.hidden)
      show(null)
  }, 300)
})

function stop() {
  scanGeneration++
  clearTimeout(frameTimer)
  cameraStream?.getTracks().forEach((track) => track.stop())
  cameraStream = undefined
  if (video.value) video.value.srcObject = null
  scanning.value = false
}

onUnmounted(() => {
  mounted = false
  clearInterval(timer)
  stop()
})

// 拍照与实时扫描共用交接码解析和验证入口。
function verifyScan(text) {
  stop()
  const payload = /^CLP:(\d+):([23456789A-HJ-NP-Z]{6})$/.exec(text)
  if (!payload || Number(payload[1]) !== props.orderId) {
    codeError.value = '二维码与当前订单不匹配，请核对后重新扫码。'
    return
  }
  entry.value = payload[2]
  emit('verify', entry.value)
}

// 摄像头权限按需请求，退出扫码或组件卸载时释放视频流。
async function camera() {
  codeError.value = ''
  scanning.value = true
  const attempt = ++scanGeneration
  try {
    await nextTick()
    const stream = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: { ideal: 'environment' }, width: { ideal: 720 } },
      audio: false,
    })
    // 用户可能在授权弹窗等待期间关闭扫码，迟到的摄像头流直接释放。
    if (attempt !== scanGeneration) {
      stream.getTracks().forEach((track) => track.stop())
      return
    }
    cameraStream = stream
    const preview = video.value
    preview.srcObject = stream
    await preview.play()
    const { default: readQr } = await import('jsqr')
    function readFrame() {
      if (attempt !== scanGeneration) return
      if (preview.readyState >= HTMLMediaElement.HAVE_CURRENT_DATA && preview.videoWidth) {
        const result = decode(readQr, preview, preview.videoWidth, preview.videoHeight, 720, 'dontInvert')
        if (result) {
          verifyScan(result.data)
          return
        }
      }
      frameTimer = setTimeout(readFrame, 150)
    }
    readFrame()
  } catch {
    if (attempt === scanGeneration) {
      stop()
      codeError.value = '摄像头无法打开，可以拍照识别或输入交接码。'
    }
  }
}

// 限制解码画布的长边，再把像素数据交给本地二维码识别库。
function decode(readQr, source, width, height, maxLength, inversionAttempts) {
  const scale = Math.min(1, maxLength / Math.max(width, height))
  const w = Math.max(1, Math.round(width * scale))
  const h = Math.max(1, Math.round(height * scale))
  if (canvas.width !== w) canvas.width = w
  if (canvas.height !== h) canvas.height = h
  pixels.fillStyle = '#fff'
  pixels.fillRect(0, 0, w, h)
  // 把视频帧或照片缩放到复用画布后取像素，减少移动端扫描的处理量。
  pixels.drawImage(source, 0, 0, w, h)
  return readQr(pixels.getImageData(0, 0, w, h).data, w, h, { inversionAttempts })
}

async function scanImage(event) {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file) return
  stop()
  codeError.value = ''
  loading.value = true
  const url = URL.createObjectURL(file)
  try {
    const { default: readQr } = await import('jsqr')
    const photo = new Image()
    photo.src = url
    await photo.decode()
    const result = decode(readQr, photo, photo.naturalWidth, photo.naturalHeight, 1600, 'attemptBoth')
    if (!result) throw new Error('没有识别结果')
    if (mounted) verifyScan(result.data)
  } catch {
    if (mounted) codeError.value = '没有识别到清晰的二维码，请重新拍摄或手动输入。'
  } finally {
    URL.revokeObjectURL(url)
    loading.value = false
  }
}

function verifyEntry() {
  stop()
  codeError.value = ''
  emit('verify', entry.value.trim().toUpperCase())
}

function openHandoff() {
  handoff.value.showModal()
  if (!props.buyer) return
  updateCountdown()
  if (!active.value || (active.value.mode === 'DYNAMIC' && !remaining.value)) show(null)
}
</script>

<template>
  <section class="form-card pickup-panel" aria-labelledby="pickup-title">
    <div class="pickup-heading">
      <span class="notification-icon"><Icon name="handshake" /></span>
      <div>
        <h2 id="pickup-title">{{ buyer ? '出示交接码' : '核验自提交接' }}</h2>
        <p class="subtle">
          {{ buyer ? '见面验货后，把码给卖家。' : '请扫描或输入买家当前显示的交接码。' }}
        </p>
      </div>
    </div>
    <button type="button" class="button primary open-handoff" @click="openHandoff">
      <Icon :name="buyer ? 'open_in_new' : 'photo_camera'" />{{ buyer ? '放大交接码' : '开始当面交接' }}
    </button>
    <dialog ref="handoff" class="picker pickup-focus" aria-labelledby="pickup-focus-title" @close="stop">
      <div class="picker-header">
        <h2 id="pickup-focus-title">{{ buyer ? '出示交接码' : '核验交接码' }}</h2>
        <button class="icon-button" type="button" aria-label="关闭当面交接" @click="handoff.close()"><Icon name="close" /></button>
      </div>
      <template v-if="buyer">
      <div class="segmented pickup-modes" aria-label="交接码类型">
        <button
          type="button"
          :disabled="loading"
          :aria-pressed="active?.mode !== 'STATIC'"
          @click="show('DYNAMIC')"
        >
          动态码
        </button>
        <button
          type="button"
          :disabled="loading"
          :aria-pressed="active?.mode === 'STATIC'"
          @click="show('STATIC')"
        >
          静态码
        </button>
      </div>
      <div v-if="active && (active.mode === 'STATIC' || remaining > 0)" class="pickup-display">
        <img class="pickup-qr" :src="image" alt="本单的交接二维码" />
        <strong class="copy-code" aria-label="六位交接码">{{ active.code }}</strong>
        <span class="subtle">{{
          active.mode === 'STATIC' ? '交接前保持有效，核验一次后失效' : `${countdown} 后自动换码`
        }}</span>
      </div>
      <p v-else-if="loading" class="subtle" role="status">正在获取交接码…</p>
      <p v-if="codeError" class="notice" role="alert">{{ codeError }}</p>
      <div class="pickup-actions">
        <button type="button" class="button" :disabled="loading" @click="show(null, !codeError)">
          <Icon name="refresh" />{{ codeError ? '重新获取' : '换一个码' }}
        </button>
      </div>
    </template>
    <template v-else>
      <div class="pickup-actions">
        <button
          v-if="cameraAvailable && !scanning"
          type="button"
          class="button primary"
          :disabled="busy"
          @click="camera"
        >
          <Icon name="photo_camera" /> 打开扫码
        </button>
        <button v-if="scanning" type="button" class="button" @click="stop">关闭摄像头</button>
        <label class="button photo-scan"
          ><Icon name="photo_camera" /> 拍照识别<input
            type="file"
            accept="image/*"
            capture="environment"
            aria-label="拍照识别二维码"
            :disabled="busy || loading"
            @change="scanImage"
        /></label>
      </div>
      <video
        v-if="scanning"
        ref="video"
        class="scanner-video"
        muted
        playsinline
        aria-label="扫描取景区域"
      ></video>
      <form class="manual-code" @submit.prevent="verifyEntry">
        <label class="field"
          >手动输入交接码<input
            v-model="entry"
            placeholder="六位数字或大写字母"
            maxlength="6"
            autocomplete="off"
            autocapitalize="characters"
            enterkeyhint="done"
            spellcheck="false"
            required
        /></label>
        <button type="submit" class="button primary" :disabled="busy || entry.trim().length !== 6">
          {{ busy ? '正在核验…' : '验证交付' }}
        </button>
      </form>
      <p v-if="codeError || error" class="notice" role="alert">{{ codeError || error }}</p>
      </template>
    </dialog>
  </section>
</template>
