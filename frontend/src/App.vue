<script setup lang="ts">
import {
  DataAnalysis,
  Document,
  HomeFilled,
  Microphone,
  Setting,
  User,
} from '@element-plus/icons-vue'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { logout as requestLogout } from './api'
import { AUTH_CHANGED_EVENT, clearToken, getToken, TOKEN_KEY } from './auth/session'
import { useCurrentUser } from './composables/useCurrentUser'
import { ROUTE_NAMES } from './router'

const router = useRouter()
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

// 先让后端删除登录态，再清本地 token；接口失败也要退出，不拦着用户
async function logout(): Promise<void> {
  await requestLogout().catch(() => undefined)
  clearToken()
  await router.push({ name: ROUTE_NAMES.LOGIN })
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
      <nav class="app-sidebar__nav" aria-label="主导航">
        <RouterLink :to="{ name: ROUTE_NAMES.HOME }"
          ><el-icon><HomeFilled /></el-icon><span>总览</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.RESUMES }"
          ><el-icon><Document /></el-icon><span>简历分析</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.MOCK_INTERVIEWS }"
          ><el-icon><Microphone /></el-icon><span>模拟面试</span></RouterLink
        >
        <RouterLink :to="{ name: ROUTE_NAMES.INTERVIEW_RECORDS }"
          ><el-icon><DataAnalysis /></el-icon><span>面试记录</span></RouterLink
        >
      </nav>
      <RouterLink :to="{ name: ROUTE_NAMES.PROFILE }" class="app-sidebar__profile"
        ><el-icon><User /></el-icon><span>个人主页</span></RouterLink
      >
      <el-dropdown class="app-sidebar__settings" trigger="click" placement="right-end">
        <button type="button" aria-label="设置">
          <el-icon><Setting /></el-icon><span>设置</span>
        </button>
        <template #dropdown>
          <el-dropdown-menu>
            <el-dropdown-item @click="logout">退出登录</el-dropdown-item>
          </el-dropdown-menu>
        </template>
      </el-dropdown>
    </el-aside>
    <el-container direction="vertical">
      <el-header v-if="!loggedIn" class="app-header">
        <div class="brand">CareerPilot</div>
        <nav>
          <RouterLink :to="{ name: ROUTE_NAMES.HOME }">首页</RouterLink
          ><RouterLink :to="{ name: ROUTE_NAMES.LOGIN }">登录</RouterLink>
        </nav>
      </el-header>
      <div v-else-if="!analysisRoute" class="app-topbar">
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
