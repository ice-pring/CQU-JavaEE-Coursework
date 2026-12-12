import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

const apiTarget = process.env.CQUPULSE_API_TARGET ?? 'http://127.0.0.1:9085'
const proxy = {
  '/api': {
    target: apiTarget,
    changeOrigin: false,
  },
}

export default defineConfig({
  plugins: [vue()],
  server: { port: 5315, proxy },
  preview: { port: 5415, proxy },
})
