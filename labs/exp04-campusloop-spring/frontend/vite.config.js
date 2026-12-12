import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const apiTarget = process.env.CAMPUSLOOP_API_TARGET ?? 'http://127.0.0.1:8084'
const proxy = { '/api': apiTarget }

export default defineConfig({
  plugins: [vue()],
  server: { port: 5314, proxy },
  preview: { port: 5414, proxy },
})
