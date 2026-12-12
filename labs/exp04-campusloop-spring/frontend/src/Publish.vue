<script setup>
import { computed, nextTick, onUnmounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import { api, readableError, session } from './api.js'
import { campuses, categories, conditions } from './catalog-options.js'
import { showFeedback } from './feedback.js'

const router = useRouter()
const route = useRoute()
const editing = computed(() => Number(route.params.id || 0))
const defaults = () => ({
  title: '',
  category: '',
  campus: session.account.campus || campuses[0],
  pickup: '',
  price: '',
  condition: '良好',
  description: '',
  defects: '',
  deliveryModes: 'PICKUP',
  model: '',
})
const form = reactive(defaults())
const photos = ref([])
const error = ref('')
const busy = ref(false)
const loading = ref(false)
const version = ref(0)
const blocked = ref(false)
const dirty = ref(false)
const saved = ref()
let draftKey = ''
let initialized = false
let completed = false

function clearPreview() {
  for (const photo of photos.value) if (photo.file) URL.revokeObjectURL(photo.url)
  photos.value = []
}
function eraseDraft() {
  saved.value = null
  try { localStorage.removeItem(draftKey) } catch { /* 浏览器私密设置可能禁止本地存储。 */ }
}

// 编辑旧商品时同步读取行版本和图集，切回发布页时恢复新商品表单上下文。
watch(editing, async (id, previous, cleanup) => {
  const request = new AbortController()
  cleanup(() => request.abort())
  initialized = completed = false
  saved.value = null
  error.value = ''
  blocked.value = dirty.value = false
  version.value = 0
  Object.assign(form, defaults())
  clearPreview()
  loading.value = Boolean(id)
  try {
    if (id) {
      const detail = await api(`/listings/${id}`, { signal: request.signal })
      if (!detail.own || detail.product.status !== 'WITHDRAWN') {
        error.value = '请先在「我的发布」中撤回商品，再修改并重新提交。'
        blocked.value = true
        return
      }
      const product = detail.product
      Object.assign(form, { title: product.title, category: product.category, campus: product.campus,
        pickup: detail.pickupPoint, price: product.price, condition: product.condition, description: detail.description,
        defects: detail.defects, deliveryModes: detail.deliveryModes, model: product.model })
      version.value = detail.rowVersion
      photos.value = detail.photos.map((url, index) => ({ url, index }))
    }
    draftKey = `campusloop4-publish-${session.account.id}-${id}-${version.value}`
    try { saved.value = JSON.parse(localStorage.getItem(draftKey)) } catch { saved.value = null }
  } catch (failure) {
    if (request.signal.aborted) return
    error.value = readableError(failure)
    blocked.value = true
  } finally {
    if (!request.signal.aborted) {
      await nextTick()
      loading.value = false
      initialized = true
    }
  }
}, { immediate: true })

// 草稿只保存可序列化的文本表单，附件文件仍由用户保管。
watch(form, () => {
  if (!initialized) return
  dirty.value = true
  // 草稿按账号、商品和行版本隔离，只保存文字，保留图继续使用已授权的原图。
  if (!saved.value) {
    try { localStorage.setItem(draftKey, JSON.stringify(form)) } catch { /* 表单仍可正常提交。 */ }
  }
})

function restoreDraft() {
  const draft = saved.value
  saved.value = null
  for (const key of Object.keys(form)) if (typeof draft?.[key] === 'string' || typeof draft?.[key] === 'number')
    form[key] = draft[key]
}

onBeforeRouteLeave(() => !dirty.value || completed || !session.account ||
  confirm('离开商品表单？文字草稿可恢复，新增照片需重新选择。'))

// 新上传的图片在预览阶段用本地对象地址，移除时释放浏览器资源。
function add(event) {
  const files = [...event.target.files]
  event.target.value = ''
  error.value = ''
  if (files.length + photos.value.length > 6) {
    error.value = '商品照片最多6张。'
    return
  }
  if (files.some((file) => file.size > 5 * 1024 * 1024)) {
    error.value = '单张照片请控制在5MiB以内。'
    return
  }
  photos.value.push(...files.map((file) => ({ file, url: URL.createObjectURL(file) })))
  dirty.value = true
}
function remove(index) {
  if (photos.value[index].file) URL.revokeObjectURL(photos.value[index].url)
  photos.value.splice(index, 1)
  dirty.value = true
}
onUnmounted(clearPreview)

// 把原图保留顺序和新增文件一起提交，编辑时附上当前商品版本。
async function publish() {
  if (!photos.value.length) {
    error.value = '请至少上传一张商品照片。'
    return
  }
  busy.value = true
  error.value = ''
  const payload = new FormData()
  const values = { ...form, pickup: form.deliveryModes === 'COURIER' ? '' : form.pickup }
  payload.append('listing', new Blob([JSON.stringify(values)], { type: 'application/json' }))
  for (const { file } of photos.value) if (file) payload.append('photos', file)
  // 重新送审时用原图索引和行版本与服务端对齐，普通发布直接提交新图。
  if (editing.value) {
    const edit = { version: version.value, retained: photos.value.filter(photo => !photo.file).map(photo => photo.index) }
    payload.append('edit', new Blob([JSON.stringify(edit)], { type: 'application/json' }))
  }
  try {
    const id = editing.value
    const item = await api(id ? `/me/listing-workspace/${id}/resubmit` : '/listings', { method: 'POST', body: payload })
    completed = true
    eraseDraft()
    await router.replace(id ? '/mine' : `/listings/${item.id}`)
    showFeedback(id ? '已重新提交，等待审核' : '商品已提交，等待审核')
  } catch (failure) {
    error.value = readableError(failure)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="heading-row">
    <div>
      <h1>{{ editing ? '修改并重新提交' : '发布闲置' }}</h1>
      <p>{{ editing ? '可保留现有照片，提交后按修改后的内容重新审核。' : '审核通过后，商品会显示在集市。' }}</p>
    </div>
  </div>
  <p v-if="loading" class="subtle" role="status">正在加载商品…</p>
  <p v-else-if="blocked" class="notice" role="alert">{{ error }}</p>
  <form v-else class="form-card publish-card" @submit.prevent="publish">
    <fieldset :disabled="busy">
      <div class="draft-line">
        <span>{{ saved ? '有一份文字草稿可以恢复' : '文字草稿保存在当前浏览器' }}</span>
        <template v-if="saved">
          <button class="text-action" type="button" @click="restoreDraft">恢复草稿</button>
          <button class="text-action" type="button" @click="eraseDraft">舍弃草稿</button>
        </template>
      </div>
      <h2>商品照片</h2>
      <p class="subtle">选1–6张JPEG或PNG照片，第一张作为封面。</p>
      <div class="upload-row">
        <label class="upload-button"
          ><Icon name="add" /><span>添加照片</span
          ><input type="file" accept="image/jpeg,image/png" multiple aria-label="添加照片" @change="add"
        /></label>
        <div class="upload-preview" v-for="({ url, file }, index) in photos" :key="url">
          <img :src="url" :alt="file?.name || '已有商品照片'" /><button
            class="icon-button"
            type="button"
            :aria-label="`移除第 ${index + 1} 张照片`"
            @click="remove(index)"
          >
            <Icon name="close" />
          </button>
        </div>
      </div>
      <h2>商品信息</h2>
      <div class="form-grid">
        <label class="field"
          >商品名称<input v-model="form.title" required maxlength="80" placeholder="例如：罗技无线鼠标"
        /></label>
        <label class="field">品牌或型号（选填）<input v-model="form.model" maxlength="60" /></label>
        <label class="field"
          >商品分类<select v-model="form.category" required>
            <option disabled value="">请选择</option>
            <option v-for="[value, label] in categories.slice(1)" :key="value" :value="value">
              {{ label }}
            </option>
          </select></label
        >
        <label class="field"
          >价格（元）<input
            v-model="form.price"
            type="number"
            min="0.01"
            max="99999999.99"
            step="0.01"
            required
        /></label>
        <label class="field"
          >所在校区<select v-model="form.campus">
            <option v-for="campus in campuses" :key="campus">{{ campus }}</option>
          </select></label
        >
        <label class="field"
          >成色<select v-model="form.condition">
            <option v-for="condition in conditions" :key="condition">{{ condition }}</option>
          </select></label
        >
        <label class="field"
          >支持的交易方式<select v-model="form.deliveryModes">
            <option value="PICKUP">校内自提</option>
            <option value="COURIER">快递配送</option>
            <option value="BOTH">两种方式均可</option>
          </select></label
        >
        <label v-if="form.deliveryModes !== 'COURIER'" class="field"
          >自提地点<input
            v-model="form.pickup"
            required
            maxlength="80"
            placeholder="例如：虎溪校区一食堂门口"
        /></label>
      </div>
      <label class="field"
        >商品描述<textarea
          v-model="form.description"
          rows="4"
          required
          maxlength="3000"
          placeholder="写明使用时间、配件和转让原因等信息"
        />
      </label>
      <label class="field"
        >使用痕迹（选填）<textarea
          v-model="form.defects"
          rows="2"
          maxlength="500"
          placeholder="例如：边角有一处细划痕"
        />
      </label>
      <p v-if="error" class="notice" role="alert">{{ error }}</p>
      <div class="action-row">
        <button type="submit" class="button primary">
          <Icon name="check" />{{ busy ? '正在提交…' : '提交审核' }}
        </button>
      </div>
    </fieldset>
  </form>
</template>
