<script setup lang="ts">
import type { FormInstance, FormRules } from 'element-plus'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { RouterLink } from 'vue-router'
import {
  getErrorMessage,
  listInterviewSessions,
  listResumes,
  type InterviewSession,
  type ResumeDetail,
} from '../api'
import { useCurrentUser } from '../composables/useCurrentUser'
import { ROUTE_NAMES } from '../router'
import {
  averageScoreOf,
  roleSummary,
  statusLabel as interviewStatusLabel,
  statusType as interviewStatusType,
} from '../utils/interview'
import { formatDate, statusLabel, statusType } from '../utils/resume'
import { t } from '../i18n'

const RECENT_SIZE = 5

const { profile, loadError, displayName, avatarText, loadProfile, saveNickname } = useCurrentUser()

const lifecycleController = new AbortController()
const resumes = ref<ResumeDetail[]>([])
const resumeTotal = ref<number | null>(null)
// 还没加载到或加载失败时为 null，和“一场都没有”的空数组区分开
const sessions = ref<InterviewSession[] | null>(null)
const activityLoading = ref(false)
const activityError = ref('')

const recentSessions = computed(() => sessions.value?.slice(0, RECENT_SIZE) ?? [])
const averageScore = computed(() => averageScoreOf(sessions.value ?? []))

const nicknameDialogVisible = ref(false)
const nicknameSaving = ref(false)
const nicknameFormRef = ref<FormInstance>()
const nicknameForm = reactive({ nickname: '' })
// 前端先拦一遍，少发无效请求；后端 UpdateNicknameRequest 还会再校验一次
const nicknameRules = computed<FormRules<typeof nicknameForm>>(() => ({
  nickname: [
    { required: true, whitespace: true, message: t('请输入昵称'), trigger: 'blur' },
    { max: 32, message: t('昵称不能超过 32 个字符'), trigger: 'blur' },
  ],
}))

/** 并行加载简历和面试；两个都成功才显示，避免统计数字只有一半是对的。 */
async function loadActivity(): Promise<void> {
  activityLoading.value = true
  activityError.value = ''
  const options = { signal: lifecycleController.signal }
  try {
    const [resumePage, sessionList] = await Promise.all([
      listResumes({ page: 1, size: RECENT_SIZE }, options),
      listInterviewSessions(options),
    ])
    resumes.value = resumePage.items
    resumeTotal.value = resumePage.total
    sessions.value = sessionList
  } catch (error: unknown) {
    if (!lifecycleController.signal.aborted) {
      activityError.value = getErrorMessage(error, t('使用记录加载失败'))
    }
  } finally {
    activityLoading.value = false
  }
}

/** 打开弹窗，输入框预先填入当前昵称。 */
function openNicknameDialog(): void {
  nicknameForm.nickname = profile.value?.nickname ?? ''
  nicknameDialogVisible.value = true
}

/** 提交新昵称；失败时提示后端返回的错误，弹窗保持打开。 */
async function submitNickname(): Promise<void> {
  if (nicknameSaving.value) return
  const valid = await nicknameFormRef.value?.validate().catch(() => false)
  if (!valid) return

  nicknameSaving.value = true
  try {
    await saveNickname(nicknameForm.nickname)
    nicknameDialogVisible.value = false
    ElMessage.success(t('昵称已更新'))
  } catch (error: unknown) {
    ElMessage.error(getErrorMessage(error, t('昵称修改失败')))
  } finally {
    nicknameSaving.value = false
  }
}

onMounted(() => void loadActivity())
onBeforeUnmount(() => lifecycleController.abort())
</script>

<template>
  <section class="page-wrap profile-page">
    <header class="page-heading">
      <div>
        <span class="eyebrow">MY PROFILE</span>
        <h1>{{ t('个人主页') }}</h1>
      </div>
    </header>

    <el-alert
      v-if="loadError"
      :title="loadError"
      type="error"
      :closable="false"
      show-icon
      class="detail-alert"
    >
      <template #default
        ><el-button size="small" @click="loadProfile">{{ t('重新加载') }}</el-button></template
      >
    </el-alert>
    <div v-else v-loading="!profile" class="content-card compact-card profile-card">
      <div class="profile-card__avatar" aria-hidden="true">
        {{ avatarText }}
      </div>
      <div class="profile-card__body">
        <h2>{{ displayName }}</h2>
        <dl v-if="profile" class="profile-card__facts">
          <div>
            <dt>{{ t('用户名') }}</dt>
            <dd>{{ profile.username }}</dd>
          </div>
          <div>
            <dt>{{ t('邮箱') }}</dt>
            <dd>{{ profile.email ?? t('未填写') }}</dd>
          </div>
          <div>
            <dt>{{ t('注册时间') }}</dt>
            <dd>{{ formatDate(profile.createdAt) }}</dd>
          </div>
        </dl>
      </div>
      <el-button :disabled="!profile" @click="openNicknameDialog">{{ t('修改昵称') }}</el-button>
    </div>

    <el-alert
      v-if="activityError"
      :title="activityError"
      type="error"
      :closable="false"
      show-icon
      class="detail-alert"
    >
      <template #default
        ><el-button size="small" @click="loadActivity">{{ t('重新加载') }}</el-button></template
      >
    </el-alert>
    <template v-else>
      <div class="interview-record-metrics">
        <article>
          <span>{{ t('简历') }}</span
          ><strong>{{ resumeTotal ?? '--' }}</strong>
        </article>
        <article>
          <span>{{ t('模拟面试') }}</span
          ><strong>{{ sessions?.length ?? '--' }}</strong>
        </article>
        <article>
          <span>{{ t('面试平均分') }}</span
          ><strong>{{ averageScore ?? '--' }}</strong>
        </article>
      </div>

      <div class="two-column">
        <section v-loading="activityLoading" class="content-card compact-card">
          <div class="card-title-row">
            <h2>{{ t('最近简历') }}</h2>
            <RouterLink :to="{ name: ROUTE_NAMES.RESUMES }">{{ t('全部简历') }}</RouterLink>
          </div>
          <el-empty v-if="resumeTotal === 0" :description="t('还没有上传简历')" :image-size="80" />
          <RouterLink
            v-for="resume in resumes"
            :key="resume.id"
            :to="{ name: ROUTE_NAMES.RESUME_DETAIL, params: { id: resume.id } }"
            class="recent-item"
          >
            <span class="recent-item__main">
              <b>{{ resume.originalFilename }}</b>
              <span>{{ formatDate(resume.createdAt) }}</span>
            </span>
            <el-tag :type="statusType(resume.status)" size="small">{{
              statusLabel(resume.status)
            }}</el-tag>
          </RouterLink>
        </section>

        <section v-loading="activityLoading" class="content-card compact-card">
          <div class="card-title-row">
            <h2>{{ t('最近面试') }}</h2>
            <RouterLink :to="{ name: ROUTE_NAMES.INTERVIEW_RECORDS }">{{
              t('全部记录')
            }}</RouterLink>
          </div>
          <el-empty
            v-if="sessions?.length === 0"
            :description="t('还没有模拟面试')"
            :image-size="80"
          />
          <div v-for="session in recentSessions" :key="session.id" class="recent-item">
            <span class="recent-item__main">
              <b>{{ roleSummary(session.jobDescription) }}</b>
              <span
                >{{ formatDate(session.startedAt) }} ·
                {{ t('{score} 分', { score: session.overallScore ?? '--' }) }}</span
              >
            </span>
            <el-tag :type="interviewStatusType(session.status)" size="small">{{
              interviewStatusLabel(session.status)
            }}</el-tag>
          </div>
        </section>
      </div>
    </template>

    <el-dialog
      v-model="nicknameDialogVisible"
      :title="t('修改昵称')"
      width="min(360px, 92vw)"
      @closed="nicknameFormRef?.clearValidate()"
    >
      <el-form
        ref="nicknameFormRef"
        :model="nicknameForm"
        :rules="nicknameRules"
        :validate-on-rule-change="false"
        label-position="top"
        @submit.prevent="submitNickname"
      >
        <el-form-item :label="t('昵称')" prop="nickname">
          <el-input
            v-model.trim="nicknameForm.nickname"
            :maxlength="32"
            show-word-limit
            :placeholder="t('请输入昵称')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="nicknameDialogVisible = false">{{ t('取消') }}</el-button>
        <el-button type="primary" :loading="nicknameSaving" @click="submitNickname">
          {{ t('保存') }}
        </el-button>
      </template>
    </el-dialog>
  </section>
</template>
