import { Agent } from 'node:http'
import { defineConfig } from 'vite'
import { createVitePlugins } from './build/vite-plugins'

const backendAgent = new Agent({ keepAlive: true })

export default defineConfig(({ command }) => ({
  // 声明文件在开发服务器中按组件变化更新；生产构建只消费已提交的声明，
  // 避免构建时改写 src/components.d.ts 并触发 Windows 文件句柄冲突。
  plugins: createVitePlugins({
    generateDeclarations: command === 'serve',
    importElementStyles: true,
  }),
  server: {
    // 本机访问 IPv6 回环地址会被拦截，固定监听 IPv4。
    host: '127.0.0.1',
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
        agent: backendAgent,
      },
    },
  },
}))
