import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'

export const pageSizes = [20, 50, 100]

export function useListPagination() {
  const route = useRoute()
  const router = useRouter()
  const page = computed(() => {
    const value = Number(route.query.page)
    return typeof route.query.page === 'string' && Number.isInteger(value) && value >= 1 && value <= 100000 ? value : 1
  })
  const pageSize = computed(() => {
    const value = Number(route.query.pageSize)
    return typeof route.query.pageSize === 'string' && pageSizes.includes(value) ? value : pageSizes[0]
  })

  function go(next) {
    router.push({ path: route.path, query: { ...route.query, page: next === 1 ? undefined : String(next) } })
  }

  function resize(size) {
    // 重新分组后从第一页开始，URL 里的原筛选条件继续有效。
    router.push({ path: route.path, query: { ...route.query, page: undefined,
      pageSize: size === pageSizes[0] ? undefined : String(size) } })
  }

  return { page, pageSize, go, resize }
}
