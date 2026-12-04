<script setup lang="ts">
import {
  DataAnalysis,
  Document,
  HomeFilled,
  Microphone,
  Setting,
  User,
} from '@element-plus/icons-vue'
import type { FormInstance, FormRules } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { RouterLink, RouterView, useRoute, useRouter } from 'vue-router'
import { getErrorMessage, getMe, logout as requestLogout, updateNickname } from './api'
import type { UserProfile } from './api/types'
import { AUTH_CHANGED_EVENT, clearToken, getToken, TOKEN_KEY } from './auth/session'
import { ROUTE_NAMES } from './router'

const router = useRouter()
const route = useRoute()
const loggedIn = ref(Boolean(getToken()))
const analysisRoute = computed(() => route.name === ROUTE_NAMES.RESUME_OPTIMIZE)

// 当前用户资料；还没加载到或加载失败时为 null
const profile = ref<UserProfile | null>(null)
// 侧边栏显示的名字：优先昵称，没有昵称用用户名，资料还没拿到时显示占位文字
const displayName = computed(() => profile.value?.nickname ?? profile.value?.username ?? '我的')

const nicknameDialogVisible = ref(false)
const nicknameSaving = ref(false)
const nicknameFormRef = ref<FormInstance>()
const nicknameForm = reactive({ nickname: '' })
// 前端先拦一遍，少发无效请求；后端 UpdateNicknameRequest 还会再校验一次
const nicknameRules: FormRules<typeof nicknameForm> = {
  nickname: [
    { required: true, whitespace: true, message: '请输入昵称', trigger: 'blur' },
    { max: 32, message: '昵称不能超过 32 个字符', trigger: 'blur' },
  ],
}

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

// 拉取当前用户资料；token 失效时 http.ts 的拦截器会跳转到登录页，这里只需要兜底
async function loadProfile(): Promise<void> {
  try {
    profile.value = await getMe()
  } catch {
    profile.value = null
  }
}

// 打开弹窗，输入框预先填入当前昵称
function openNicknameDialog(): void {
  nicknameForm.nickname = profile.value?.nickname ?? ''
  nicknameDialogVisible.value = true
}

// 提交新昵称：成功就用返回的资料刷新侧边栏并关闭弹窗；失败就提示后端返回的错误，弹窗保持打开
async function submitNickname(): Promise<void> {
  if (nicknameSaving.value) return
  const valid = await nicknameFormRef.value?.validate().catch(() => false)
  if (!valid) return

  nicknameSaving.value = true
  try {
    profile.value = await updateNickname({ nickname: nicknameForm.nickname })
    nicknameDialogVisible.value = false
    ElMessage.success('昵称已更新')
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, '昵称修改失败'))
  } finally {
    nicknameSaving.value = false
  }
}

// 登录、退出都会改变 loggedIn：登录后拉取资料，退出后清空；immediate 让页面刚打开时也执行一次
watch(
  loggedIn,
  (isLoggedIn) => {
    if (isLoggedIn) {
      loadProfile()
    } else {
      profile.value = null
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
      <el-button link class="app-sidebar__profile" :title="displayName" @click="openNicknameDialog"
        ><el-icon><User /></el-icon
        ><span class="app-sidebar__profile-name">{{ displayName }}</span></el-button
      >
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
    <el-dialog
      v-model="nicknameDialogVisible"
      title="修改昵称"
      width="min(360px, 92vw)"
      @closed="nicknameFormRef?.clearValidate()"
    >
      <el-form
        ref="nicknameFormRef"
        :model="nicknameForm"
        :rules="nicknameRules"
        label-position="top"
        @submit.prevent="submitNickname"
      >
        <el-form-item label="昵称" prop="nickname">
          <el-input
            v-model.trim="nicknameForm.nickname"
            :maxlength="32"
            show-word-limit
            placeholder="请输入昵称"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nicknameDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="nicknameSaving" @click="submitNickname">
          保存
        </el-button>
      </template>
    </el-dialog>
  </el-container>
</template>
