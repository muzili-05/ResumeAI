<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, RouterView, useRouter } from 'vue-router'
import { AUTH_CHANGED_EVENT, clearToken, getToken, TOKEN_KEY } from './auth/session'
import { ROUTE_NAMES } from './router'

const router = useRouter()
const loggedIn = ref(Boolean(getToken()))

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
    <el-header class="app-header">
      <div class="brand">ResumeAI</div>
      <nav>
        <RouterLink :to="{ name: ROUTE_NAMES.HOME }">首页</RouterLink>
        <RouterLink v-if="loggedIn" :to="{ name: ROUTE_NAMES.RESUMES }">简历解析</RouterLink>
        <RouterLink v-if="loggedIn" :to="{ name: ROUTE_NAMES.JOB_IMPORTS }">岗位导入</RouterLink>
        <RouterLink v-if="loggedIn" :to="{ name: ROUTE_NAMES.MOCK_INTERVIEWS }">
          模拟面试
        </RouterLink>
        <RouterLink :to="{ name: ROUTE_NAMES.PROJECT_ANALYSIS }">项目解析</RouterLink>
        <RouterLink v-if="!loggedIn" :to="{ name: ROUTE_NAMES.LOGIN }">登录</RouterLink>
        <el-button v-else link class="logout-button" @click="logout">退出登录</el-button>
      </nav>
    </el-header>
    <el-main>
      <RouterView />
    </el-main>
  </el-container>
</template>
