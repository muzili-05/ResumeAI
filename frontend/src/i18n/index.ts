import { ref, watch } from 'vue'
import { en } from './en'
import { serverMessagesEn } from './server-messages'

const LOCALE_KEY = 'resumeai_locale'

export type Locale = 'zh' | 'en'
/** 能翻译的界面文案，用中文原文当 key；词典里没有的写进代码会类型报错。 */
export type Message = keyof typeof en

/** 当前语言，全站共用一份，改它页面立即切换。 */
export const locale = ref<Locale>(localStorage.getItem(LOCALE_KEY) === 'en' ? 'en' : 'zh')

watch(
  locale,
  (value) => {
    document.documentElement.lang = value === 'en' ? 'en' : 'zh-CN'
    localStorage.setItem(LOCALE_KEY, value)
  },
  { immediate: true },
)

/** 取当前语言的文案，{name} 换成对应的参数。 */
export function t(message: Message, params: Record<string, string | number> = {}): string {
  const text = locale.value === 'en' ? en[message] : message
  return text.replace(/\{(\w+)\}/g, (_, name: string) => String(params[name]))
}

/** 后端返回的中文提示：英文界面按原文查词典，没收录的用 fallback。 */
export function serverText(message: string, fallback: string): string {
  return locale.value === 'en' ? (serverMessagesEn[message] ?? fallback) : message
}

/** 日期格式化用的语言代码。 */
export function dateLocale(): string {
  return locale.value === 'en' ? 'en-US' : 'zh-CN'
}
