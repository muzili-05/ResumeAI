import { Agent } from 'node:http'
import { defineConfig } from 'vite'
import { createVitePlugins } from './build/vite-plugins'

const backendAgent = new Agent({ keepAlive: true })

export default defineConfig({
  plugins: createVitePlugins({ generateDeclarations: true, importElementStyles: true }),
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true,
        agent: backendAgent,
      },
    },
  },
})
