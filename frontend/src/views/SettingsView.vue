<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus'
import { reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { getErrorMessage, logout as requestLogout } from '../api'
import { clearToken } from '../auth/session'
import { useCurrentUser } from '../composables/useCurrentUser'
import { ROUTE_NAMES } from '../router'

const router = useRouter()
const { profile, loadError, loadProfile, saveNickname } = useCurrentUser()

const saving = ref(false)
const loggingOut = ref(false)
const formRef = ref<FormInstance>()
const form = reactive({ nickname: '' })
// 前端先拦一遍，少发无效请求；后端 UpdateNicknameRequest 还会再校验一次
const rules: FormRules<typeof form> = {
  nickname: [
    { required: true, whitespace: true, message: '请输入昵称', trigger: 'blur' },
    { max: 32, message: '昵称不能超过 32 个字符', trigger: 'blur' },
  ],
}

// 资料是异步加载的，拿到后再填进输入框；保存成功后也会走到这里
watch(
  profile,
  (current) => {
    form.nickname = current?.nickname ?? ''
  },
  { immediate: true },
)

/** 保存昵称，成功后右上角和个人主页同步更新。 */
async function submitNickname(): Promise<void> {
  if (saving.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    await saveNickname(form.nickname)
    ElMessage.success('昵称已更新')
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, '昵称修改失败'))
  } finally {
    saving.value = false
  }
}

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
        <h1>设置</h1>
      </div>
    </header>

    <section class="content-card compact-card">
      <h2>个人资料</h2>
      <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon>
        <template #default
          ><el-button size="small" @click="loadProfile">重新加载</el-button></template
        >
      </el-alert>
      <el-form
        v-else
        ref="formRef"
        v-loading="!profile"
        class="settings-form"
        :model="form"
        :rules="rules"
        label-position="top"
        @submit.prevent="submitNickname"
      >
        <el-form-item label="昵称" prop="nickname">
          <el-input
            v-model.trim="form.nickname"
            :maxlength="32"
            show-word-limit
            placeholder="请输入昵称"
          />
        </el-form-item>
        <el-button type="primary" native-type="submit" :loading="saving">保存</el-button>
      </el-form>
    </section>

    <section class="content-card compact-card">
      <h2>账号</h2>
      <div class="settings-row">
        <p class="muted">退出后需要重新输入用户名和密码才能登录。</p>
        <el-button type="danger" plain :loading="loggingOut" @click="logout">退出登录</el-button>
      </div>
    </section>
  </section>
</template>
