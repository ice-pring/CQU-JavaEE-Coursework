/**
 * CQU Pulse 前端应用入口与 Vue Router 路由配置（配合后端 SpaForwardController 支持 History 刷新回退）。
 */
import { createApp } from 'vue'
import { createRouter, createWebHistory } from 'vue-router'
import App from './App.vue'
import { applyThemeAttributes, feedState } from './api.js'
import './styles.css'

// 挂载前同步写入 data-skin / data-mode，避免首屏配色闪烁（FOUC）
applyThemeAttributes()

const router = createRouter({
  history: createWebHistory(),
  // 返回首页且存在滚动恢复标记时交出控制权，由 NewsHome 在缓存首帧渲染后还原位置
  scrollBehavior(to, from, saved) {
    if (to.path === '/' && feedState.restoreScroll) {
      return false
    }
    if (saved) return saved
    return { top: 0 }
  },
  // 按页面动态分包加载；文章详情限制纯数字 ID，兜底未知路径回退首页
  routes: [
    { path: '/', component: () => import('./NewsHome.vue'), meta: { title: 'CQU Pulse · 重大脉动' } },
    { path: '/articles/:id(\\d+)', component: () => import('./ArticleReader.vue'), meta: { title: '新闻阅读 · CQU Pulse' } },
    { path: '/insights', component: () => import('./InsightsView.vue'), meta: { title: '校园数据洞察 · CQU Pulse' } },
    { path: '/me', component: () => import('./ReaderSpace.vue'), meta: { title: '个人阅读空间 · CQU Pulse' } },
    { path: '/admin', component: () => import('./CrawlerConsole.vue'), meta: { title: '爬虫观测控制台 · CQU Pulse' } },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

// 路由切换后同步页面标题（文章详情加载正文后会进一步覆写）
router.afterEach((to) => {
  if (to.meta?.title) document.title = to.meta.title
})

createApp(App).use(router).mount('#app')
