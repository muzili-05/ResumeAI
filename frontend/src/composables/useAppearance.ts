import { ref, watch } from 'vue'
import type { Message } from '../i18n'

const FONT_SIZE_KEY = 'resumeai_font_size'
const FONT_FAMILY_KEY = 'resumeai_font_family'

interface AppearanceOption {
  value: string
  label: Message
}

// 选项的值对应 styles.css 里 html[data-font-size]、html[data-font-family] 的取值
export const FONT_SIZE_OPTIONS: AppearanceOption[] = [
  { value: 'small', label: '小' },
  { value: 'standard', label: '标准' },
  { value: 'large', label: '大' },
]
export const FONT_FAMILY_OPTIONS: AppearanceOption[] = [
  { value: 'default', label: '默认' },
  { value: 'song', label: '宋体' },
  { value: 'kai', label: '楷体' },
]

const fontSize = ref('standard')
const fontFamily = ref('default')

/** 应用启动时调用一次：读出上次的选择，之后每次改动立即生效并保存在本浏览器。 */
export function initAppearance(): void {
  fontSize.value = localStorage.getItem(FONT_SIZE_KEY) ?? 'standard'
  fontFamily.value = localStorage.getItem(FONT_FAMILY_KEY) ?? 'default'
  watch(
    [fontSize, fontFamily],
    ([size, family]) => {
      document.documentElement.dataset.fontSize = size
      document.documentElement.dataset.fontFamily = family
      localStorage.setItem(FONT_SIZE_KEY, size)
      localStorage.setItem(FONT_FAMILY_KEY, family)
    },
    { immediate: true },
  )
}

/** 当前的字号和字体，供设置页读取和修改。 */
export function useAppearance() {
  return { fontSize, fontFamily }
}
