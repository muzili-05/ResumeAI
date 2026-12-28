<script setup lang="ts">
import { computed, nextTick, reactive, ref } from 'vue'
import type { FormInstance, FormRules } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { getErrorMessage, login, register } from '../api'
import { setToken } from '../auth/session'
import { ROUTE_NAMES } from '../router'
import { t } from '../i18n'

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
    { required: true, whitespace: true, message: t('请输入用户名'), trigger: 'blur' },
    {
      ...(mode.value === 'register' ? { min: 3 } : {}),
      max: 64,
      message:
        mode.value === 'register' ? t('用户名长度应为 3-64 个字符') : t('用户名不能超过 64 个字符'),
      trigger: 'blur',
    },
  ],
  password: [
    { required: true, message: t('请输入密码'), trigger: 'blur' },
    {
      ...(mode.value === 'register' ? { min: 6 } : {}),
      max: 72,
      message:
        mode.value === 'register' ? t('密码长度应为 6-72 个字符') : t('密码不能超过 72 个字符'),
      trigger: 'blur',
    },
  ],
  email:
    mode.value === 'register'
      ? [{ type: 'email', message: t('请输入正确的邮箱地址'), trigger: ['blur', 'change'] }]
      : [],
}))

function resolveSafeRedirect(): string | { name: typeof ROUTE_NAMES.HOME } {
  const fallback = { name: ROUTE_NAMES.HOME } as const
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
    ElMessage.success(mode.value === 'login' ? t('登录成功') : t('注册成功'))
    await router.push(resolveSafeRedirect())
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, t('操作失败，请检查用户名和密码')))
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <section class="auth-card">
    <h2>{{ mode === 'login' ? t('登录 ResumeAI') : t('注册 ResumeAI') }}</h2>
    <p class="muted">{{ t('登录后，你的简历和面试记录将保存在本地数据库中。') }}</p>
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      :validate-on-rule-change="false"
      label-position="top"
      status-icon
      @submit.prevent="submit"
    >
      <el-form-item :label="t('用户名')" prop="username">
        <el-input
          v-model.trim="form.username"
          :maxlength="64"
          autocomplete="username"
          :placeholder="t('请输入用户名')"
        />
      </el-form-item>
      <el-form-item :label="t('密码')" prop="password">
        <el-input
          v-model="form.password"
          type="password"
          :maxlength="72"
          show-password
          :autocomplete="mode === 'login' ? 'current-password' : 'new-password'"
          :placeholder="t('请输入密码')"
        />
      </el-form-item>
      <el-form-item v-if="mode === 'register'" :label="t('邮箱（可选）')" prop="email">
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
        {{ mode === 'login' ? t('登录') : t('注册并登录') }}
      </el-button>
    </el-form>
    <el-button link type="primary" :disabled="loading" @click="switchMode">
      {{ mode === 'login' ? t('没有账号？立即注册') : t('已有账号？返回登录') }}
    </el-button>
  </section>
</template>
