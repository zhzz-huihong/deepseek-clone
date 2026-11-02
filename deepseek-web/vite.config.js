import vue from '@vitejs/plugin-vue'
import { defineConfig } from 'vite'
import { fileURLToPath, URL } from 'node:url'

// https://vite.dev/config/
export default defineConfig({
  plugins: [vue()],

  resolve: {
    alias: {
      '@': fileURLToPath(
        new URL('./src', import.meta.url)
      )
    }
  },

  // 增加开发代理，避免本地跨域问题
  server: {
    proxy: {
      '/api': {
        target: 'http://localhost:10080', // 代理目标地址
        changeOrigin: true, // 是否改变请求源
      }
    }
  }
})
