import { computed, createApp, reactive } from 'vue'
import { provideGlobalConfig } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import en from 'element-plus/es/locale/lang/en'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import App from './App.vue'
import { initAppearance } from './composables/useAppearance'
import { locale } from './i18n'
import router from './router'
import './styles.css'

const app = createApp(App)

// 组件库自带的文案（例如分页的“10 条/页”）跟着当前语言走；弹窗只在启动时取一次配置，所以要传同一个响应式对象
provideGlobalConfig(
  reactive({ locale: computed(() => (locale.value === 'en' ? en : zhCn)) }),
  app,
  true,
)

// 挂载前就设好字号和字体，避免页面先按默认样式闪一下
initAppearance()

app.use(router).mount('#app')
