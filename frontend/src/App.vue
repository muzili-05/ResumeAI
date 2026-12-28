<script setup lang="ts">
import {
  ChatDotRound,
  DataAnalysis,
  Document,
  HomeFilled,
  Collection,
  Promotion,
  Setting,
  User,
} from '@element-plus/icons-vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute } from 'vue-router'
import { AUTH_CHANGED_EVENT, getToken, TOKEN_KEY } from './auth/session'
import LanguageSwitch from './components/LanguageSwitch.vue'
import { useCurrentUser } from './composables/useCurrentUser'
import { ROUTE_NAMES } from './router'
import { t } from './i18n'

const route = useRoute()
const loggedIn = ref(Boolean(getToken()))
const analysisRoute = computed(() => route.name === ROUTE_NAMES.RESUME_OPTIMIZE)

const { displayName, avatarText, loadProfile, clearProfile } = useCurrentUser()

function refreshAuthState() {
  loggedIn.value = Boolean(getToken())
}

function handleStorageChange(event: StorageEvent): void {
  if (event.key === TOKEN_KEY || event.key === null) {
    refreshAuthState()
  }
}

// 登录、退出都会改变 loggedIn：登录后拉取资料，退出后清空；immediate 让页面刚打开时也执行一次
watch(
  loggedIn,
  (isLoggedIn) => {
    if (isLoggedIn) {
      loadProfile()
    } else {
      clearProfile()
    }
  },
  { immediate: true },
)

onMounted(() => {
  window.addEventListener(AUTH_CHANGED_EVENT, refreshAuthState)
  window.addEventListener('storage', handleStorageChange)
})
onBeforeUnmount(() => {
  window.removeEventListener(AUTH_CHANGED_EVENT, refreshAuthState)
  window.removeEventListener('storage', handleStorageChange)
})
</script>

<template>
  <el-container class="app-shell">
    <el-aside v-if="loggedIn && !analysisRoute" class="app-sidebar" width="88px">
      <div class="brand brand--compact">CP</div>
      <nav class="app-sidebar__nav" :aria-label="t('主导航')">
        <RouterLink :to="{ name: ROUTE_NAMES.HOME }"
          ><el-icon><HomeFilled /></el-icon><span>{{ t('总览') }}</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.RESUMES }"
          ><el-icon><Document /></el-icon><span>{{ t('简历分析') }}</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.MOCK_INTERVIEWS }"
          ><el-icon><ChatDotRound /></el-icon><span>{{ t('模拟面试') }}</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.INTERVIEW_RECORDS }"
          ><el-icon><DataAnalysis /></el-icon><span>{{ t('面试记录') }}</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.KNOWLEDGE }"
          ><el-icon><Collection /></el-icon><span>{{ t('知识库') }}</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.JOB_APPLICATIONS }"
          ><el-icon><Promotion /></el-icon><span>{{ t('投递记录') }}</span></RouterLink
        >
      </nav>
      <RouterLink :to="{ name: ROUTE_NAMES.PROFILE }" class="app-sidebar__profile"
        ><el-icon><User /></el-icon><span>{{ t('个人主页') }}</span></RouterLink
      >
      <RouterLink :to="{ name: ROUTE_NAMES.SETTINGS }" class="app-sidebar__settings"
        ><el-icon><Setting /></el-icon><span>{{ t('设置') }}</span></RouterLink
      >
    </el-aside>
    <el-container direction="vertical">
      <el-header v-if="!loggedIn" class="app-header">
        <div class="brand">CareerPilot</div>
        <nav>
          <RouterLink :to="{ name: ROUTE_NAMES.HOME }">{{ t('首页') }}</RouterLink
          ><RouterLink :to="{ name: ROUTE_NAMES.LOGIN }">{{ t('登录') }}</RouterLink
          ><LanguageSwitch />
        </nav>
      </el-header>
      <div v-else-if="!analysisRoute" class="app-topbar">
        <LanguageSwitch />
        <RouterLink
          :to="{ name: ROUTE_NAMES.PROFILE }"
          class="app-topbar__user"
          :title="displayName"
        >
          <span class="app-topbar__avatar" aria-hidden="true">{{ avatarText }}</span>
          <span class="app-topbar__name">{{ displayName }}</span>
        </RouterLink>
      </div>
      <el-main :class="['app-main', { 'app-main--analysis': analysisRoute }]"
        ><RouterView
      /></el-main>
    </el-container>
  </el-container>
</template>
