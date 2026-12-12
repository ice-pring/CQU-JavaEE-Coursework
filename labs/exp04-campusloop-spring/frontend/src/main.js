import { createApp, watch } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import { accountHome, readSession, session } from './api.js'
import './style.css'
import './auth-scene.css'
import './workspace.css'
import './parity.css'
import './skins.css'

const member = ['MEMBER']
const reviewer = ['REVIEWER', 'ADMIN']
const market = () => import('./Catalog.vue')
const router = createRouter({
  history: createWebHistory(),
  scrollBehavior(to, from, saved) {
    if (saved) return saved
    if (to.path !== from.path) return { top: 0 }
  },
  routes: [
    { path: '/', redirect: '/market' },
    { path: '/login', component: () => import('./Login.vue'), meta: { title: '登录' } },
    { path: '/market', component: market, meta: { title: '闲置集市', roles: member, view: 'market' } },
    {
      path: '/favorites',
      component: market,
      meta: { title: '我的收藏', roles: member, view: 'favorites' },
    },
    { path: '/mine', component: () => import('./ManageListings.vue'), meta: { title: '我的发布', roles: member } },
    {
      path: '/orders',
      component: () => import('./Orders.vue'),
      meta: { title: '我的交易', roles: member },
    },
    {
      path: '/orders/:id(\\d+)',
      component: () => import('./OrderDetail.vue'),
      meta: { title: '订单详情', roles: member },
    },
    {
      path: '/messages/:id(\\d+)?',
      component: () => import('./Messages.vue'),
      meta: { title: '消息', roles: member },
    },
    {
      path: '/members/:id(\\d+)',
      component: () => import('./Profile.vue'),
      meta: { title: '个人主页', roles: member },
    },
    {
      path: '/account',
      component: () => import('./Account.vue'),
      meta: { title: '个人中心', roles: member },
    },
    { path: '/settings', component: () => import('./MemberSettings.vue'), meta: { title: '资料设置', roles: member, view: 'profile' } },
    { path: '/addresses', component: () => import('./MemberSettings.vue'), meta: { title: '地址管理', roles: member, view: 'addresses' } },
    { path: '/hidden', component: () => import('./MemberSettings.vue'), meta: { title: '不感兴趣的商品', roles: member, view: 'hidden' } },
    {
      path: '/help',
      component: () => import('./Help.vue'),
      meta: { title: '使用帮助', private: true },
    },
    {
      path: '/review',
      component: market,
      meta: { title: '审核工作台', roles: reviewer, view: 'review' },
    },
    {
      path: '/listings/:id(\\d+)',
      component: () => import('./ListingDetail.vue'),
      meta: { title: '商品详情', private: true },
    },
    {
      path: '/publish',
      component: () => import('./Publish.vue'),
      meta: { title: '发布闲置', roles: member },
    },
    { path: '/mine/:id(\\d+)/edit', component: () => import('./Publish.vue'), meta: { title: '修改商品', roles: member } },
    {
      path: '/notifications',
      redirect: { path: '/messages', query: { pane: 'notices' } },
    },
    {
      path: '/admin',
      component: () => import('./Workspace.vue'),
      meta: { title: '管理工作台', roles: ['ADMIN'], view: 'admin' },
    },
    { path: '/governance', component: () => import('./Governance.vue'), meta: { title: '账号与权限', roles: ['ADMIN'] } },
    ...[['audit', '审计记录'], ['operations', '运行中心'], ['exports', '导出任务']].map(([view, title]) => ({
      path: '/' + view, component: () => import('./AdminRecords.vue'), meta: { title, roles: ['ADMIN'], view },
    })),
    { path: '/:fallback(.*)*', redirect: '/' },
  ],
})

// 首次受限路由等待会话读取完成，避免身份尚未恢复时误跳转到登录页。
const ready = readSession().catch(() => {})
// 导航守卫负责把用户引导到正确页面，资源访问权限仍由对应接口执行。
router.beforeEach(async (to) => {
  await ready
  if (!session.account && (to.meta.private || to.meta.roles)) return '/login'
  if (
    session.account &&
    (to.path === '/login' || (to.meta.roles && !to.meta.roles.includes(session.account.kind)))
  ) {
    return accountHome()
  }
})
// 页面标题随路由更新，保留统一的品牌前缀，便于辨认浏览器标签页。
router.afterEach((to) => {
  document.title = `CampusLoop · ${to.meta.title ?? '校园二手交易'}`
})
watch(
  () => session.account,
  (account, previous) => {
    if (!account && previous && router.currentRoute.value.path !== '/login') router.replace('/login')
  },
)

createApp(App).use(router).mount('#app')
