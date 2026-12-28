import { computed, ref } from 'vue'
import { getErrorMessage, getMe, updateNickname } from '../api'
import type { UserProfile } from '../api/types'
import { t } from '../i18n'

// 放在函数外面：右上角和个人主页拿到的是同一份资料，一处修改两处同步
const profile = ref<UserProfile | null>(null)
const loadError = ref('')

/** 当前登录用户的资料，右上角和个人主页共用。 */
export function useCurrentUser() {
  // 优先显示昵称，没有昵称用用户名，资料还没拿到时显示占位文字
  const displayName = computed(
    () => profile.value?.nickname ?? profile.value?.username ?? t('我的'),
  )
  // 没有头像图片，用名字的第一个字代替
  const avatarText = computed(() => displayName.value.charAt(0).toUpperCase())

  /** 拉取资料；token 失效时 http.ts 的拦截器会跳转到登录页，这里只记录错误文案。 */
  async function loadProfile(): Promise<void> {
    loadError.value = ''
    try {
      profile.value = await getMe()
    } catch (error: unknown) {
      profile.value = null
      loadError.value = getErrorMessage(error, t('个人资料加载失败'))
    }
  }

  /** 保存昵称，用接口返回的资料更新页面；失败时抛给调用方提示。 */
  async function saveNickname(nickname: string): Promise<void> {
    profile.value = await updateNickname({ nickname })
  }

  /** 退出登录时清空资料。 */
  function clearProfile(): void {
    profile.value = null
    loadError.value = ''
  }

  return { profile, loadError, displayName, avatarText, loadProfile, saveNickname, clearProfile }
}
