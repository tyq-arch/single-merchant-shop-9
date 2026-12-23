import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

// 开发期把前端与智能体接口代理到后端，保证开发/生产环境前端代码零差异。
// 见 docs/04-前端技术栈调研报告.md 第 3.2 节。
const backend = {
  target: 'http://127.0.0.1:8000',
  changeOrigin: false,
  xfwd: true,
}

// 开发与预览共用同一份代理表，避免两种模式行为不一致
const proxyTable = {
  '/api': backend,
  '/uploads': backend,
  '/.well-known': backend,
  '/carts': backend,
  '/checkout_sessions': backend,
}

export default defineConfig({
  plugins: [
    vue(),
    // Element Plus 按需引入：模板中用到哪个组件就打包哪个组件及其样式
    AutoImport({
      resolvers: [ElementPlusResolver({ importStyle: 'css' })],
      dts: false,
    }),
    Components({
      resolvers: [ElementPlusResolver({ importStyle: 'css' })],
      directives: true,
      dts: false,
    }),
  ],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  build: {
    // 弱网/公网隧道下，请求数比体积更致命（1 Mbps 下每次往返都要几十到几百毫秒）。
    // 合掉按路由拆碎的 CSS，并把第三方库并成大块，首屏请求从上百个降到个位数。
    cssCodeSplit: false,
    rollupOptions: {
      output: {
        manualChunks(id) {
          if (!id.includes('node_modules')) return
          if (id.includes('element-plus')) return 'element-plus'
          if (id.includes('/vue/') || id.includes('vue-router') || id.includes('pinia')) return 'vue-vendor'
          return 'vendor'
        },
      },
    },
  },
  server: {
    host: true,
    port: 5173,
    // 允许任意隧道域名（trycloudflare / cpolar / natapp 等），仅开发演示使用
    allowedHosts: true,
    proxy: proxyTable,
  },
  // 生产构建预览：直接吃 dist 里的打包产物，代理与开发期保持一致，
  // 端口故意也用 5173，这样 cpolar 隧道不用改本地地址就能切到生产模式。
  // 见 docs/04-前端技术栈调研报告.md 第 3.2 节。
  preview: {
    host: true,
    port: 5173,
    strictPort: true,
    allowedHosts: true,
    proxy: proxyTable,
  },
})
