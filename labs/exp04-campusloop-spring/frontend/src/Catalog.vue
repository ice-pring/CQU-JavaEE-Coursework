<script setup>
import { computed, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import Icon from './Icon.vue'
import CampusOrbit from './CampusOrbit.vue'
import MarketPresence from './MarketPresence.vue'
import ListingCard from './ListingCard.vue'
import PageNavigation from './PageNavigation.vue'
import { api, readableError } from './api.js'
import { campuses, categories, conditions, delivery } from './catalog-options.js'
import { useListPagination } from './list-pagination.js'

const route = useRoute()
const router = useRouter()
const { page, pageSize, go, resize } = useListPagination()
const view = computed(() => route.meta.view)
const market = computed(() => view.value === 'market')
const favorites = computed(() => view.value === 'favorites')
const endpoint = computed(
  () =>
    ({ market: '/listings', favorites: '/me/favorites', review: '/work/reviews' })[
      view.value
    ],
)
const results = ref(null)
const error = ref('')
const busy = ref(false)
const revision = ref(0)
const random = ref(null)
const retiringRandom = ref(null)
const randomBusy = ref(false)
const randomError = ref('')
const picker = ref()
let request
let randomRequest

const activeCategory = computed(() => typeof route.query.category === 'string' ? route.query.category : '')
const marketFilterKeys = ['campus', 'condition', 'delivery', 'sort', 'budget', 'strategy', 'pickup']
const defaultStrategy = 'CONDITION_FIRST'
function readFilters(query) {
  const values = Object.fromEntries(marketFilterKeys.map((key) => [
    key, typeof query[key] === 'string' ? query[key] : '',
  ]))
  values.strategy ||= defaultStrategy
  return values
}
function filterValues(values) {
  const preferred = values.sort === 'preferred'
  return {
    ...values,
    budget: String(values.budget).trim(),
    strategy: preferred && values.strategy !== defaultStrategy ? values.strategy : '',
    pickup: preferred ? values.pickup.trim() : '',
  }
}

// 分类切换即时更新列表，筛选栏的草稿等到提交才进入 URL。
const appliedFilters = computed(() => readFilters(route.query))
const draft = reactive(readFilters(route.query))
watch(
  [() => route.path, ...marketFilterKeys.map((key) => () => route.query[key])],
  () => Object.assign(draft, appliedFilters.value),
)
const pendingFilters = computed(() => filterValues(draft))
const filtersChanged = computed(() => {
  const applied = filterValues(appliedFilters.value)
  return marketFilterKeys.some((key) => pendingFilters.value[key] !== applied[key])
})
const hasAppliedFilters = computed(() => marketFilterKeys.some((key) => route.query[key]))
const canClearFilters = computed(() => filtersChanged.value || hasAppliedFilters.value)

function commitFilters(filters) {
  const query = { ...route.query, page: undefined }
  for (const key of marketFilterKeys) query[key] = filters[key] || undefined
  router.push({ path: '/market', query })
}

function applyFilters() {
  if (filtersChanged.value) commitFilters(pendingFilters.value)
}

function clearFilters() {
  Object.assign(draft, readFilters({}))
  if (hasAppliedFilters.value) commitFilters({})
}

watch(
  () => [endpoint.value, route.query, revision.value],
  async ([path, query], previous) => {
    request?.abort()
    if (!path) return
    if (path !== previous?.[0]) results.value = null
    const pending = new AbortController()
    request = pending
    busy.value = true
    error.value = ''
    try {
      const params = new URLSearchParams(
        Object.entries(query).filter(([, value]) => typeof value === 'string'),
      )
      if (market.value || favorites.value) {
        params.set('page', String(page.value))
        params.set('pageSize', String(pageSize.value))
      }
      const data = await api(`${path}?${params}`, { signal: pending.signal })
      if (pending === request) results.value = data
    } catch (failure) {
      if (pending === request && failure.name !== 'AbortError') {
        error.value = readableError(failure)
        results.value = null
      }
    } finally {
      if (pending === request) busy.value = false
    }
  },
  { immediate: true },
)
onUnmounted(() => {
  request?.abort()
  resetPicker()
})
watch(market, visible => { if (!visible) resetPicker() })

function updateQuery(name, value) {
  const query = { ...route.query, page: undefined, [name]: value ? String(value) : undefined }
  router.push({ path: route.path, query })
}

function chooseCategory(value) {
  if (value !== activeCategory.value) updateQuery('category', value)
}

function removeHidden(id) {
  if (results.value?.items.some((item) => item.id === id)) {
    // 先移除被隐藏的卡片，再从服务端补齐当前页和总数。
    results.value.items = results.value.items.filter((item) => item.id !== id)
    results.value.total--
    revision.value++
  }
}

function favorite(id, saved) {
  const item = results.value?.items.find((candidate) => candidate.id === id)
  if (!item) return
  item.favorite = saved
  if (view.value === 'favorites' && !saved) {
    results.value.items = results.value.items.filter((item) => item.id !== id)
    results.value.total--
    revision.value++
  }
}

async function draw(open = false) {
  const dialog = picker.value
  if (open && !dialog.open) dialog.showModal()
  // 本轮抽取和收牌结束后才允许下一次刷新，弹窗操作区始终留在原位。
  if (randomBusy.value || retiringRandom.value) return
  const previous = random.value
  const pending = new AbortController()
  randomRequest = pending
  randomBusy.value = true
  randomError.value = ''
  try {
    const next = await api(`/listings/random?previous=${previous?.id ?? 0}`, { signal: pending.signal })
    // 只剩同一商品或系统开启减少动态效果时直接更新卡片。
    if (previous && previous.id !== next.id && !matchMedia('(prefers-reduced-motion: reduce)').matches) {
      // 封面短暂预载，下一张卡片从叠层升起时就能显示商品图。
      await prepareCover(next.cover)
      if (randomRequest !== pending || !dialog.open) return
      retiringRandom.value = previous
    }
    if (randomRequest === pending && dialog.open) random.value = next
  } catch (failure) {
    if (randomRequest === pending && dialog.open) randomError.value = readableError(failure)
  } finally {
    if (randomRequest === pending) {
      randomRequest = undefined
      randomBusy.value = false
    }
  }
}

async function prepareCover(src) {
  const cover = new Image()
  cover.src = src
  let timer
  try {
    await Promise.race([cover.decode(), new Promise(resolve => { timer = setTimeout(resolve, 320) })])
  } catch {
    // 图片解码失败仍可显示商品信息。
  } finally {
    clearTimeout(timer)
  }
}

function resetPicker() {
  // 关闭后废弃本轮响应；保留当前商品编号供下次抽取避开重复。
  randomRequest?.abort()
  randomRequest = undefined
  randomBusy.value = false
  retiringRandom.value = null
}
</script>

<template>
  <section v-if="market" class="market-hero">
    <div>
      <h1><span>好东西，</span><span>值得再遇见。</span></h1>
      <p>把闲置分享给需要的同学，让每一件好物继续发光。</p>
      <div class="market-actions">
        <RouterLink class="button primary" to="/publish"><Icon name="add" />发布我的闲置</RouterLink>
        <button class="button" type="button" @click="draw(true)"><Icon name="auto_awesome" />随机好物</button>
        <span class="market-delivery"><Icon name="handshake" />校内自提 · 快递配送</span>
      </div>
      <MarketPresence />
    </div>
    <div class="market-mark"><CampusOrbit animated /></div>
  </section>
  <section v-else class="heading-row">
    <div>
      <h1>{{ route.meta.title }}</h1>
      <p v-if="view === 'review'">查看待处理的商品与图片，核对后提交结果。</p>
      <p v-if="favorites">收藏的在售、预订与已售商品都在这里。</p>
    </div>
  </section>
  <section class="catalog-tools" v-if="market || favorites || view === 'review'">
    <div v-if="market || favorites" class="chips categories" aria-label="商品分类">
      <button
        v-for="[value, label, icon] in categories"
        :key="value"
        type="button"
        :aria-pressed="activeCategory === value"
        @click="chooseCategory(value)"
      >
        <Icon :name="icon === 'devices' ? 'laptop' : icon" />{{ label }}
      </button>
    </div>
    <form v-if="market" class="filters market-filters" aria-label="集市筛选" @submit.prevent="applyFilters">
      <label>
        <span>校区</span>
        <select v-model="draft.campus">
          <option value="">全部校区</option>
          <option v-for="label in campuses" :key="label">{{ label }}</option>
        </select>
      </label>
      <label>
        <span>成色</span>
        <select v-model="draft.condition">
          <option value="">全部成色</option>
          <option v-for="label in conditions" :key="label">{{ label }}</option>
        </select>
      </label>
      <label>
        <span>交易方式</span>
        <select v-model="draft.delivery">
          <option value="">全部方式</option>
          <option v-for="[value, label] in delivery" :key="value" :value="value">{{ label }}</option>
        </select>
      </label>
      <label>
        <span>排序</span>
        <select v-model="draft.sort">
          <option value="">默认排序</option>
          <option value="relevance" v-if="route.query.q || draft.sort === 'relevance'">相关度优先</option>
          <option value="latest">最新发布</option>
          <option value="price-low">价格从低到高</option>
          <option value="price-high">价格从高到低</option>
          <option value="preferred">偏好优先</option>
        </select>
      </label>
      <label class="market-budget">
        <span>预算上限</span>
        <input v-model="draft.budget" type="number" min="0.01" max="99999999.99" step="0.01"
          inputmode="decimal" placeholder="不限" aria-label="预算上限（元）" />
      </label>
      <div v-if="draft.sort === 'preferred'" class="market-preferences">
        <label><span>排序侧重</span>
          <select v-model="draft.strategy">
            <option :value="defaultStrategy">成色优先</option>
            <option value="BUDGET_FIRST">预算优先</option>
            <option value="LOCATION_FIRST">自提地点优先</option>
          </select>
        </label>
        <label><span>偏好地点</span>
          <input v-model="draft.pickup" maxlength="80" placeholder="例如：图书馆南门" />
        </label>
        <p v-if="appliedFilters.sort === 'preferred'" class="subtle">可展开商品的匹配分数查看各项贡献。</p>
      </div>
      <div class="market-filter-actions">
        <button class="button primary" type="submit" :disabled="!filtersChanged">应用</button>
        <button v-if="canClearFilters" type="button" class="reset-filters" @click="clearFilters">清除条件</button>
      </div>
    </form>
    <div v-else-if="view === 'review'" class="filters">
      <label>
        <span>校区</span>
        <select :value="appliedFilters.campus" @change="updateQuery('campus', $event.target.value)">
          <option value="">全部校区</option>
          <option v-for="label in campuses" :key="label">{{ label }}</option>
        </select>
      </label>
    </div>
  </section>
  <p v-if="error" class="notice" role="alert">{{ error }}</p>
  <section class="result-area" :aria-busy="busy" aria-label="商品列表">
    <p v-if="busy && !results" class="subtle" role="status">正在加载商品…</p>
    <template v-else-if="results">
      <div class="results-head">
        <h2>{{ market ? '在售好物' : view === 'review' ? '等待审核' : route.meta.title }}</h2>
        <div class="results-page-tools">
          <span class="subtle">{{ results.total }} 件商品</span>
          <PageNavigation v-if="market || favorites" :page="results.page" :pages="results.pages" :page-size="pageSize"
            :busy="busy" @go="go" @resize="resize" />
        </div>
      </div>
      <div v-if="results.items.length" class="product-grid">
        <ListingCard
          v-for="item in results.items"
          :key="item.id"
          :item="item"
          :score="results.scores?.[item.id]"
          @favorite="favorite"
          @hidden="removeHidden"
        />
      </div>
      <p v-else class="empty">{{ market ? '没有找到符合条件的商品。' : '这里暂无商品。' }}</p>
      <div v-if="view === 'review' && results.pages > 1" class="paging">
        <button
          class="button"
          type="button"
          :disabled="results.page <= 1"
          @click="updateQuery('page', results.page - 1)"
        >
          上一页</button
        ><span>{{ results.page }} / {{ results.pages }}</span
        ><button
          class="button"
          type="button"
          :disabled="results.page >= results.pages"
          @click="updateQuery('page', results.page + 1)"
        >
          下一页
        </button>
      </div>
    </template>
  </section>
  <dialog ref="picker" class="picker random-picker" v-if="market" aria-labelledby="picker-title" @close="resetPicker">
    <div class="picker-header">
      <h2 id="picker-title">随机好物</h2>
      <button class="icon-button" type="button" aria-label="关闭" @click="picker.close()">
        <Icon name="close" />
      </button>
    </div>
    <div v-if="random" class="random-stack" :class="{ cycling: retiringRandom }" aria-live="polite">
      <article
        v-for="item in (retiringRandom ? [random, retiringRandom] : [random])"
        :key="item.id"
        class="random-card"
        :class="{ 'random-card-out': item.id === retiringRandom?.id }"
        :aria-hidden="item.id === retiringRandom?.id ? 'true' : undefined"
        @animationend.self="item.id === retiringRandom?.id && (retiringRandom = null)"
      >
        <img :src="item.cover" alt="" />
        <div class="random-card-content">
          <h3>{{ item.title }}</h3>
          <p><strong class="price">¥ {{ item.price }}</strong><span class="subtle">{{ item.campus }}</span></p>
        </div>
      </article>
    </div>
    <p v-if="randomError" class="notice" role="alert">{{ randomError }}</p>
    <p v-else-if="!random && randomBusy" class="subtle" role="status">正在挑选…</p>
    <div class="action-row picker-actions">
      <button class="button picker-refresh" type="button" :aria-disabled="randomBusy || Boolean(retiringRandom)" @click="draw()">
        <Icon name="refresh" />刷新
      </button>
      <RouterLink
        v-if="random"
        :to="{ path: `/listings/${random.id}`, query: { from: route.fullPath } }"
        custom
        v-slot="{ href, navigate }"
      >
        <a
          :href="href"
          class="button primary"
          :aria-disabled="Boolean(retiringRandom)"
          @click="retiringRandom ? $event.preventDefault() : navigate($event)"
        >查看详情</a>
      </RouterLink>
    </div>
  </dialog>
</template>
