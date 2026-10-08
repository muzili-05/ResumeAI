<script setup lang="ts">
import { DataAnalysis, Document, HomeFilled, Microphone, Setting } from '@element-plus/icons-vue'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { AUTH_CHANGED_EVENT, clearToken, getToken, TOKEN_KEY } from './auth/session'
import { ROUTE_NAMES } from './router'

const router = useRouter()
const route = useRoute()
const loggedIn = ref(Boolean(getToken()))
const analysisRoute = computed(() => route.name === ROUTE_NAMES.RESUME_OPTIMIZE)

function refreshAuthState() {
  loggedIn.value = Boolean(getToken())
}

function handleStorageChange(event: StorageEvent): void {
  if (event.key === TOKEN_KEY || event.key === null) {
    refreshAuthState()
  }
}

async function logout(): Promise<void> {
  clearToken()
  await router.push({ name: ROUTE_NAMES.LOGIN })
}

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
      <el-button link class="app-sidebar__logout" @click="logout"
        ><el-icon><Setting /></el-icon><span>退出</span></el-button
      >
    </el-aside>
    <el-container>
      <el-header v-if="!loggedIn" class="app-header">
        <div class="brand">CareerPilot</div>
        <nav>
          <RouterLink :to="{ name: ROUTE_NAMES.HOME }">首页</RouterLink
          ><RouterLink :to="{ name: ROUTE_NAMES.LOGIN }">登录</RouterLink>
        </nav>
      </el-header>
      <el-main :class="['app-main', { 'app-main--analysis': analysisRoute }]"
        ><RouterView
      /></el-main>
    </el-container>
  </el-container>
</template>
