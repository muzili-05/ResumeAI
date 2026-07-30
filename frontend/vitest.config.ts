import { defineConfig } from 'vitest/config'
import { createVitePlugins } from './build/vite-plugins'

export default defineConfig({
  plugins: createVitePlugins({ generateDeclarations: false, importElementStyles: false }),
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.ts'],
    restoreMocks: true,
  },
})
