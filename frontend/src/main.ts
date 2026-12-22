import { createApp } from 'vue'
import { provideGlobalConfig } from 'element-plus'
import 'element-plus/es/components/message-box/style/css'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import App from './App.vue'
import { initAppearance } from './composables/useAppearance'
import router from './router'
import './styles.css'

const app = createApp(App)

// Element Plus 默认使用英文文案；这里统一改为中文（例如分页的“10 条/页”）。
provideGlobalConfig({ locale: zhCn }, app, true)

// 挂载前就设好字号和字体，避免页面先按默认样式闪一下
initAppearance()

app.use(router).mount('#app')
