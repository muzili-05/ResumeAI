<script setup lang="ts">
import { computed, nextTick, reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { getErrorMessage, login, register } from '../api'
import { setToken } from '../auth/session'
import { ROUTE_NAMES } from '../router'

type AuthMode = 'login' | 'register'

interface AuthForm {
  username: string
  password: string
  email: string
}

const route = useRoute()
const router = useRouter()
const formRef = ref<FormInstance>()
const mode = ref<AuthMode>('login')
const loading = ref(false)
const form = reactive<AuthForm>({ username: '', password: '', email: '' })

const rules = computed<FormRules<AuthForm>>(() => ({
  username: [
    { required: true, whitespace: true, message: '请输入用户名', trigger: 'blur' },
    {
      ...(mode.value === 'register' ? { min: 3 } : {}),
      max: 64,
      message:
        mode.value === 'register' ? '用户名长度应为 3-64 个字符' : '用户名不能超过 64 个字符',
      trigger: 'blur',
    },
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    {
      ...(mode.value === 'register' ? { min: 6 } : {}),
      max: 72,
      message: mode.value === 'register' ? '密码长度应为 6-72 个字符' : '密码不能超过 72 个字符',
      trigger: 'blur',
    },
  ],
  email:
    mode.value === 'register'
      ? [{ type: 'email', message: '请输入正确的邮箱地址', trigger: ['blur', 'change'] }]
      : [],
}))

function resolveSafeRedirect(): string | { name: typeof ROUTE_NAMES.RESUMES } {
  const fallback = { name: ROUTE_NAMES.RESUMES } as const
  const redirect = route.query.redirect
  if (
    typeof redirect !== 'string' ||
    !redirect.startsWith('/') ||
    redirect.startsWith('//') ||
    redirect.includes('\\')
  ) {
    return fallback
  }

  try {
    const resolved = router.resolve(redirect)
    if (resolved.name === ROUTE_NAMES.NOT_FOUND || resolved.name === ROUTE_NAMES.LOGIN) {
      return fallback
    }
    return resolved.fullPath
  } catch {
    return fallback
  }
}

async function switchMode(): Promise<void> {
  if (loading.value) return
  mode.value = mode.value === 'login' ? 'register' : 'login'
  form.email = ''
  await nextTick()
  formRef.value?.clearValidate()
}

async function submit(): Promise<void> {
  if (loading.value) return

  loading.value = true
  try {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return

    const username = form.username.trim()
    const result =
      mode.value === 'login'
        ? await login({ username, password: form.password })
        : await register({
            username,
            password: form.password,
            email: form.email.trim() || undefined,
          })

    setToken(result.token)
    ElMessage.success(mode.value === 'login' ? '登录成功' : '注册成功')
    await router.push(resolveSafeRedirect())
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, '操作失败，请检查用户名和密码'))
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section class="auth-card">
    <h2>{{ mode === 'login' ? '登录 ResumeAI' : '注册 ResumeAI' }}</h2>
    <p class="muted">登录后，你的简历和面试记录将保存在本地数据库中。</p>
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-position="top"
      status-icon
      @submit.prevent="submit"
    >
      <el-form-item label="用户名" prop="username">
        <el-input
          v-model.trim="form.username"
          :maxlength="64"
          autocomplete="username"
          placeholder="请输入用户名"
        />
      </el-form-item>
      <el-form-item label="密码" prop="password">
        <el-input
          v-model="form.password"
          type="password"
          :maxlength="72"
          show-password
          :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
          placeholder="请输入密码"
        />
      </el-form-item>
      <el-form-item v-if="mode === 'register'" label="邮箱（可选）" prop="email">
        <el-input
          v-model.trim="form.email"
          :maxlength="128"
          autocomplete="email"
          placeholder="name@example.com"
        />
      </el-form-item>
      <el-button
        native-type="submit"
        type="primary"
        :loading="loading"
        :disabled="loading"
        class="auth-submit"
      >
        {{ mode === 'login' ? '登录' : '注册并登录' }}
      </el-button>
    </el-form>
    <el-button link type="primary" :disabled="loading" @click="switchMode">
      {{ mode === 'login' ? '没有账号？立即注册' : '已有账号？返回登录' }}
    </el-button>
  </section>
</template>
