<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink, type RouteLocationRaw } from 'vue-router'
import {
  getErrorMessage,
  listAiJobs,
  listInterviewSessions,
  listResumes,
  type InterviewSession,
  type ResumeDetail,
} from '../api'
import type { AiJobSummary } from '../api/types'
import { ROUTE_NAMES } from '../router'
import { roleSummary } from '../utils/interview'
import { AI_JOB_STATUS_LABELS, formatDate } from '../utils/resume'
import { t } from '../i18n'

const RECENT_SIZE = 5

interface NextStep {
  title: string
  description: string
  action: string
  to: RouteLocationRaw
}

const lifecycleController = new AbortController()
const latestResume = ref<ResumeDetail>()
// 最新上传的那份可能还没解析好，岗位匹配只能用解析完成的，所以分开存
const parsedResume = ref<ResumeDetail>()
const jobs = ref<AiJobSummary[]>([])
const sessions = ref<InterviewSession[]>([])
const loading = ref(true)
const loadError = ref('')

const recentJobs = computed(() => jobs.value.slice(0, RECENT_SIZE))

/** 从上往下判断，第一条符合的就是当前该做的事。 */
const nextStep = computed<NextStep>(() => {
  if (!latestResume.value) {
    return {
      title: t('上传你的第一份简历'),
      description: t('上传 PDF 后会自动解析，岗位匹配和模拟面试都从这份简历开始。'),
      action: t('上传简历'),
      to: { name: ROUTE_NAMES.RESUMES },
    }
  }

  const activeSession = sessions.value.find((session) => session.status === 'ACTIVE')
  if (activeSession) {
    return {
      title: t('继续没答完的面试'),
      description: roleSummary(activeSession.jobDescription),
      action: t('继续面试'),
      to: { name: ROUTE_NAMES.MOCK_INTERVIEWS, query: { sessionId: activeSession.id } },
    }
  }

  if (!parsedResume.value) {
    const failed = latestResume.value.status === 'FAILED'
    return {
      title: failed ? t('简历解析失败了') : t('简历正在解析'),
      description: latestResume.value.originalFilename,
      action: failed ? t('查看原因') : t('查看进度'),
      to: { name: ROUTE_NAMES.RESUME_DETAIL, params: { id: latestResume.value.id } },
    }
  }

  if (!jobs.value.some((job) => job.score !== null)) {
    return {
      title: t('看看简历和目标岗位有多匹配'),
      description: t('粘贴一份岗位 JD，得到匹配分、缺少的技能和修改建议。'),
      action: t('开始岗位匹配'),
      to: { name: ROUTE_NAMES.RESUME_OPTIMIZE, params: { id: parsedResume.value.id } },
    }
  }

  const lastSession = sessions.value[0]
  return {
    title: lastSession ? t('再练一场模拟面试') : t('来一场模拟面试'),
    description: lastSession
      ? t('上次得了 {score} 分，看看这次能不能更高。', {
          score: lastSession.overallScore ?? '--',
        })
      : t('AI 会根据简历和岗位 JD 提问、追问，并给每个回答打分。'),
    action: t('开始面试'),
    to: { name: ROUTE_NAMES.MOCK_INTERVIEWS },
  }
})

/** 先并行加载简历和面试，再查简历的匹配记录；任何一步失败都整体报错，避免给出错误的下一步。 */
async function loadWorkbench(): Promise<void> {
  loading.value = true
  loadError.value = ''
  const options = { signal: lifecycleController.signal }
  try {
    const [latestPage, parsedPage, sessionList] = await Promise.all([
      listResumes({ page: 1, size: 1 }, options),
      listResumes({ page: 1, size: 1, status: 'PARSED' }, options),
      listInterviewSessions(options),
    ])
    const parsed = parsedPage.items[0]
    jobs.value = parsed ? await listAiJobs(parsed.id, options) : []
    latestResume.value = latestPage.items[0]
    parsedResume.value = parsed
    sessions.value = sessionList
  } catch (error: unknown) {
    if (!lifecycleController.signal.aborted) {
      loadError.value = getErrorMessage(error, t('总览加载失败'))
    }
  } finally {
    loading.value = false
  }
}

onMounted(() => void loadWorkbench())
onBeforeUnmount(() => lifecycleController.abort())
</script>

<template>
  <section class="page-wrap workbench">
    <header class="page-heading">
      <div>
        <span class="eyebrow">OVERVIEW</span>
        <h1>{{ t('总览') }}</h1>
      </div>
    </header>

    <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon>
      <template #default
        ><el-button size="small" @click="loadWorkbench">{{ t('重新加载') }}</el-button></template
      >
    </el-alert>
    <div v-else-if="loading" v-loading="true" class="workbench__loading" />
    <template v-else>
      <section class="content-card compact-card workbench-next">
        <div>
          <span class="eyebrow">{{ t('下一步') }}</span>
          <h2>{{ nextStep.title }}</h2>
          <p class="muted">{{ nextStep.description }}</p>
        </div>
        <el-button type="primary" size="large" @click="$router.push(nextStep.to)">
          {{ nextStep.action }}
        </el-button>
      </section>

      <section class="content-card compact-card">
        <div class="card-title-row">
          <h2>{{ t('最近的岗位匹配') }}</h2>
          <RouterLink
            v-if="parsedResume"
            :to="{ name: ROUTE_NAMES.RESUME_OPTIMIZE, params: { id: parsedResume.id } }"
            >{{ t('匹配新岗位') }}</RouterLink
          >
        </div>
        <p v-if="parsedResume" class="muted workbench__resume">
          {{ t('简历：{name}', { name: parsedResume.originalFilename }) }}
        </p>
        <el-empty
          v-if="!parsedResume || recentJobs.length === 0"
          :description="
            parsedResume ? t('这份简历还没有匹配过岗位') : t('简历解析完成后可以匹配岗位')
          "
          :image-size="80"
        />
        <template v-else>
          <RouterLink
            v-for="job in recentJobs"
            :key="job.id"
            :to="{
              name: ROUTE_NAMES.RESUME_OPTIMIZE,
              params: { id: parsedResume.id },
              query: { aiJobId: job.id },
            }"
            class="recent-item"
          >
            <span class="recent-item__main">
              <b>{{ job.jobTitle || t('未命名岗位') }}</b>
              <span>{{ formatDate(job.createdAt) }}</span>
            </span>
            <strong v-if="job.score !== null" class="workbench__score">{{
              t('{score} 分', { score: job.score })
            }}</strong>
            <el-tag v-else type="info" size="small">{{
              t(AI_JOB_STATUS_LABELS[job.status])
            }}</el-tag>
          </RouterLink>
        </template>
      </section>
    </template>
  </section>
</template>
