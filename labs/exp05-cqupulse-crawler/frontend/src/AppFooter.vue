<script setup>
/**
 * 全局站点页脚（AppFooter）：提供站内导航与开放数据出口（RSS / .ics / CSV）。
 * 通过 `CustomEvent` 与全局命令面板/快捷键弹窗解耦通信，并按 RBAC 仅对 `ADMIN` 展示控制台入口。
 */
import { useRouter } from 'vue-router'
import { authState } from './api.js'
import BrandMark from './BrandMark.vue'

const router = useRouter()

function openCommandPalette() {
  window.dispatchEvent(new CustomEvent('cqupulse:open-palette'))
}

function openShortcuts() {
  window.dispatchEvent(new CustomEvent('cqupulse:open-shortcuts'))
}
</script>

<template>
  <!-- .no-print 确保打印文章时隐藏页脚 -->
  <footer class="app-footer no-print">
    <div class="ft-inner">
      <!-- 品牌署名 -->
      <div class="ft-brand">
        <BrandMark :size="24" />
        <div>
          <strong>CQU Pulse · 重大脉动</strong>
          <div class="ft-sub">一所大学，正在发生 · 重庆大学校园多源资讯与日程平台</div>
        </div>
      </div>

      <!-- 站内导航与开放数据出口 -->
      <div class="ft-links">
        <button @click="router.push('/')">新闻主页</button>
        <button @click="router.push('/insights')">校园洞察</button>
        <button @click="router.push('/me')">个人空间</button>
        <button v-if="authState.authenticated && authState.role === 'ADMIN'" @click="router.push('/admin')">爬虫控制台</button>
        <button class="mono" @click="openCommandPalette">⌘K 命令面板</button>
        <button class="mono" @click="openShortcuts">? 快捷键</button>
        <a href="/api/articles/rss.xml" target="_blank" rel="noopener">RSS 2.0 订阅</a>
        <a href="/api/articles/events.ics">批量日程 .ics</a>
        <a href="/api/articles/export?format=csv">导出 CSV</a>
      </div>
    </div>
  </footer>
</template>

<style scoped>
/* 页脚容器与定宽居中排版 */
.app-footer {
  border-top: 1px solid var(--border);
  background: var(--surface);
  margin-top: 24px;
}
.ft-inner {
  max-width: 1280px;
  margin: 0 auto;
  padding: 22px 24px 28px;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 14px 24px;
}

/* 左侧品牌标识区 */
.ft-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13.5px;
}
.ft-sub {
  font-size: 12px;
  color: var(--muted);
  margin-top: 2px;
}

/* 右侧导航与开放数据链接组 */
.ft-links {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  font-size: 12.5px;
  color: var(--muted);
}
.ft-links button, .ft-links a {
  border: none;
  background: transparent;
  padding: 0;
  color: var(--muted);
  font-size: 12.5px;
}
.ft-links button:hover, .ft-links a:hover {
  color: var(--accent);
  text-decoration: underline;
}
</style>
