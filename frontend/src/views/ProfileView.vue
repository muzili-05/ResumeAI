<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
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

const RECENT_SIZE = 5

const { profile, loadError, displayName, avatarText, loadProfile } = useCurrentUser()

const lifecycleController = new AbortController()
const resumes = ref<ResumeDetail[]>([])
const resumeTotal = ref<number | null>(null)
// 还没加载到或加载失败时为 null，和“一场都没有”的空数组区分开
const sessions = ref<InterviewSession[] | null>(null)
const activityLoading = ref(false)
const activityError = ref('')

const recentSessions = computed(() => sessions.value?.slice(0, RECENT_SIZE) ?? [])
const averageScore = computed(() => averageScoreOf(sessions.value ?? []))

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
      activityError.value = getErrorMessage(error, '使用记录加载失败')
    }
  } finally {
    activityLoading.value = false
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
        <h1>个人主页</h1>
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
        ><el-button size="small" @click="loadProfile">重新加载</el-button></template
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
            <dt>用户名</dt>
            <dd>{{ profile.username }}</dd>
          </div>
          <div>
            <dt>邮箱</dt>
            <dd>{{ profile.email ?? '未填写' }}</dd>
          </div>
          <div>
            <dt>注册时间</dt>
            <dd>{{ formatDate(profile.createdAt) }}</dd>
          </div>
        </dl>
      </div>
      <RouterLink :to="{ name: ROUTE_NAMES.SETTINGS }" class="profile-card__edit"
        >编辑资料</RouterLink
      >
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
        ><el-button size="small" @click="loadActivity">重新加载</el-button></template
      >
    </el-alert>
    <template v-else>
      <div class="interview-record-metrics">
        <article>
          <span>简历</span><strong>{{ resumeTotal ?? '--' }}</strong>
        </article>
        <article>
          <span>模拟面试</span><strong>{{ sessions?.length ?? '--' }}</strong>
        </article>
        <article>
          <span>面试平均分</span><strong>{{ averageScore ?? '--' }}</strong>
        </article>
      </div>

      <div class="two-column">
        <section v-loading="activityLoading" class="content-card compact-card">
          <div class="card-title-row">
            <h2>最近简历</h2>
            <RouterLink :to="{ name: ROUTE_NAMES.RESUMES }">全部简历</RouterLink>
          </div>
          <el-empty v-if="resumeTotal === 0" description="还没有上传简历" :image-size="80" />
          <RouterLink
            v-for="resume in resumes"
            :key="resume.id"
            :to="{ name: ROUTE_NAMES.RESUME_DETAIL, params: { id: resume.id } }"
            class="profile-recent-item"
          >
            <span class="profile-recent-item__main">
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
            <h2>最近面试</h2>
            <RouterLink :to="{ name: ROUTE_NAMES.INTERVIEW_RECORDS }">全部记录</RouterLink>
          </div>
          <el-empty v-if="sessions?.length === 0" description="还没有模拟面试" :image-size="80" />
          <div v-for="session in recentSessions" :key="session.id" class="profile-recent-item">
            <span class="profile-recent-item__main">
              <b>{{ roleSummary(session.jobDescription) }}</b>
              <span
                >{{ formatDate(session.startedAt) }} · {{ session.overallScore ?? '--' }} 分</span
              >
            </span>
            <el-tag :type="interviewStatusType(session.status)" size="small">{{
              interviewStatusLabel(session.status)
            }}</el-tag>
          </div>
        </section>
      </div>
    </template>
  </section>
</template>
