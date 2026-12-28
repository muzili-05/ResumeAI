<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { logout as requestLogout } from '../api'
import { clearToken } from '../auth/session'
import { FONT_FAMILY_OPTIONS, FONT_SIZE_OPTIONS, useAppearance } from '../composables/useAppearance'
import { ROUTE_NAMES } from '../router'
import { t } from '../i18n'

const router = useRouter()
const { fontSize, fontFamily } = useAppearance()
const loggingOut = ref(false)

/** 先让后端删除登录态，再清本地 token；接口失败也要退出，不拦着用户。 */
async function logout(): Promise<void> {
  loggingOut.value = true
  await requestLogout().catch(() => undefined)
  clearToken()
  await router.push({ name: ROUTE_NAMES.LOGIN })
}
</script>

<template>
  <section class="page-wrap settings-page">
    <header class="page-heading">
      <div>
        <span class="eyebrow">SETTINGS</span>
        <h1>{{ t('设置') }}</h1>
      </div>
    </header>

    <section class="content-card compact-card">
      <h2>{{ t('显示') }}</h2>
      <p class="muted">{{ t('选择后立即生效，只保存在当前浏览器。') }}</p>
      <div class="settings-row">
        <span>{{ t('字号') }}</span>
        <el-radio-group v-model="fontSize" :aria-label="t('字号')">
          <el-radio-button
            v-for="option in FONT_SIZE_OPTIONS"
            :key="option.value"
            :value="option.value"
            >{{ t(option.label) }}</el-radio-button
          >
        </el-radio-group>
      </div>
      <div class="settings-row">
        <span>{{ t('字体') }}</span>
        <el-radio-group v-model="fontFamily" :aria-label="t('字体')">
          <el-radio-button
            v-for="option in FONT_FAMILY_OPTIONS"
            :key="option.value"
            :value="option.value"
            >{{ t(option.label) }}</el-radio-button
          >
        </el-radio-group>
      </div>
    </section>

    <section class="content-card compact-card">
      <h2>{{ t('账号') }}</h2>
      <div class="settings-row">
        <span>{{ t('退出后需要重新输入用户名和密码才能登录。') }}</span>
        <el-button type="danger" plain :loading="loggingOut" @click="logout">{{
          t('退出登录')
        }}</el-button>
      </div>
    </section>
  </section>
</template>
