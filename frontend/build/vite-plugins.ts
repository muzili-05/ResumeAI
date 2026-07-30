import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'

interface VitePluginOptions {
  generateDeclarations: boolean
  importElementStyles: boolean
}

export function createVitePlugins(options: VitePluginOptions) {
  const elementPlusResolver = () =>
    ElementPlusResolver({ importStyle: options.importElementStyles ? 'css' : false })

  return [
    vue(),
    AutoImport({
      imports: ['vue', 'vue-router'],
      resolvers: [elementPlusResolver()],
      dts: options.generateDeclarations ? 'src/auto-imports.d.ts' : false,
    }),
    Components({
      resolvers: [elementPlusResolver()],
      dts: options.generateDeclarations ? 'src/components.d.ts' : false,
    }),
  ]
}
