<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import {
  finishInterview,
  getErrorMessage,
  getInterviewSession,
  listInterviewSessions,
  listResumes,
  startInterview,
  submitInterviewAnswer,
  type InterviewSession,
  type ResumeDetail,
} from '../api'
import { t } from '../i18n'

const MAX_JOB_DESCRIPTION_LENGTH = 20_000
const MAX_ANSWER_LENGTH = 10_000
const MIN_EFFECTIVE_ANSWER_LENGTH = 10

const route = useRoute()
const lifecycleController = new AbortController()
const resumes = ref<ResumeDetail[]>([])
const sessions = ref<InterviewSession[]>([])
const resumeId = ref<number>()
const jobDescription = ref('')
const active = ref<InterviewSession | null>(null)
const answer = ref('')
const overviewLoading = ref(false)
const overviewError = ref('')
const starting = ref(false)
const submitting = ref(false)
const finishing = ref(false)
const openingSessionId = ref<number | null>(null)

const parsedResumes = computed(() => resumes.value.filter((item) => item.status === 'PARSED'))
const actionPending = computed(
  () => starting.value || submitting.value || finishing.value || openingSessionId.value !== null,
)

function normalizeSessionSummary(session: InterviewSession): InterviewSession {
  return { ...session, turns: [] }
}

async function loadOverview(): Promise<void> {
  if (overviewLoading.value || lifecycleController.signal.aborted) return

  overviewLoading.value = true
  overviewError.value = ''
  try {
    const [resumePage, sessionItems] = await Promise.all([
      listResumes({ page: 1, size: 50, status: 'PARSED' }, { signal: lifecycleController.signal }),
      listInterviewSessions({ signal: lifecycleController.signal }),
    ])
    resumes.value = resumePage.items
    sessions.value = sessionItems.map(normalizeSessionSummary)

    const selectedResumeStillExists = resumePage.items.some((item) => item.id === resumeId.value)
    if (!selectedResumeStillExists) {
      resumeId.value = resumePage.items[0]?.id
    }
  } catch (error: unknown) {
    if (!lifecycleController.signal.aborted) {
      overviewError.value = getErrorMessage(error, t('加载面试数据失败'))
    }
  } finally {
    overviewLoading.value = false
  }
}

function showActionError(error: unknown, fallback: string): void {
  if (!lifecycleController.signal.aborted) {
    ElMessage.error(getErrorMessage(error, fallback))
  }
}

function effectiveAnswerLength(value: string): number {
  return value.match(/[\p{L}\p{N}]/gu)?.length ?? 0
}

async function start(): Promise<void> {
  if (actionPending.value || overviewLoading.value) return

  const normalizedJobDescription = jobDescription.value.trim()
  if (!resumeId.value || !normalizedJobDescription) {
    ElMessage.warning(t('请选择已解析简历并输入岗位 JD'))
    return
  }
  if (normalizedJobDescription.length > MAX_JOB_DESCRIPTION_LENGTH) {
    ElMessage.warning(t('岗位 JD 不能超过 {max} 个字符', { max: MAX_JOB_DESCRIPTION_LENGTH }))
    return
  }

  starting.value = true
  try {
    active.value = await startInterview(
      { resumeId: resumeId.value, jobDescription: normalizedJobDescription },
      { signal: lifecycleController.signal },
    )
    answer.value = ''
    ElMessage.success(t('AI 面试官已生成第一道题'))
    await loadOverview()
  } catch (error: unknown) {
    showActionError(error, t('开始面试失败'))
  } finally {
    starting.value = false
  }
}

async function submitAnswer(): Promise<void> {
  if (!active.value || actionPending.value) return

  const normalizedAnswer = answer.value.trim()
  if (!normalizedAnswer) {
    ElMessage.warning(t('请先填写回答'))
    return
  }
  if (effectiveAnswerLength(normalizedAnswer) < MIN_EFFECTIVE_ANSWER_LENGTH) {
    ElMessage.warning(
      t('回答至少需要包含 {min} 个有效文字或数字', { min: MIN_EFFECTIVE_ANSWER_LENGTH }),
    )
    return
  }
  if (normalizedAnswer.length > MAX_ANSWER_LENGTH) {
    ElMessage.warning(t('回答不能超过 {max} 个字符', { max: MAX_ANSWER_LENGTH }))
    return
  }

  submitting.value = true
  try {
    active.value = await submitInterviewAnswer(
      active.value.id,
      { answer: normalizedAnswer },
      { signal: lifecycleController.signal },
    )
    answer.value = ''
    ElMessage.success(active.value.status === 'COMPLETED' ? t('面试完成') : t('已评分并生成追问'))
    await loadOverview()
  } catch (error: unknown) {
    showActionError(error, t('提交回答失败'))
  } finally {
    submitting.value = false
  }
}

async function finish(): Promise<void> {
  if (!active.value || actionPending.value || active.value.turns.length === 0) return

  finishing.value = true
  try {
    active.value = await finishInterview(active.value.id, {
      signal: lifecycleController.signal,
    })
    ElMessage.success(t('面试已结束并生成总评'))
    await loadOverview()
  } catch (error: unknown) {
    showActionError(error, t('结束面试失败'))
  } finally {
    finishing.value = false
  }
}

async function openSession(sessionId: number): Promise<void> {
  if (actionPending.value || overviewLoading.value) return

  openingSessionId.value = sessionId
  try {
    active.value = await getInterviewSession(sessionId, {
      signal: lifecycleController.signal,
    })
    answer.value = ''
  } catch (error: unknown) {
    showActionError(error, t('加载会话详情失败'))
  } finally {
    openingSessionId.value = null
  }
}

onMounted(async () => {
  await loadOverview()
  // 从总览点“继续面试”过来时，直接打开那一场
  const sessionId = Number(route.query.sessionId)
  if (sessionId) await openSession(sessionId)
})
onBeforeUnmount(() => lifecycleController.abort())
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading">
      <div>
        <span class="eyebrow">AI MOCK INTERVIEW</span>
        <h1>{{ t('基于简历的模拟面试') }}</h1>
      </div>
      <el-tag type="success">{{ t('最多 5 轮 · 动态追问 · 每轮评分 · 异常自动降级') }}</el-tag>
    </header>

    <div class="interview-layout">
      <aside v-loading="overviewLoading" class="content-card compact-card interview-setup">
        <h2>{{ t('面试设置') }}</h2>
        <div v-if="overviewError" class="resume-list-error">
          <el-alert :title="overviewError" type="error" :closable="false" show-icon />
          <el-button :loading="overviewLoading" @click="loadOverview">{{ t('重试') }}</el-button>
        </div>
        <el-alert
          v-else-if="!overviewLoading && parsedResumes.length === 0"
          :title="t('暂无已解析简历，请先到简历解析页面上传并等待解析完成')"
          type="warning"
          :closable="false"
          show-icon
        />

        <el-form label-position="top" @submit.prevent="start">
          <el-form-item :label="t('选择已解析简历')">
            <el-select
              v-model="resumeId"
              :placeholder="t('请选择')"
              :disabled="actionPending || parsedResumes.length === 0"
              style="width: 100%"
            >
              <el-option
                v-for="item in parsedResumes"
                :key="item.id"
                :label="item.originalFilename"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item :label="t('目标岗位 JD')">
            <el-input
              v-model="jobDescription"
              type="textarea"
              :rows="7"
              :maxlength="MAX_JOB_DESCRIPTION_LENGTH"
              show-word-limit
              :placeholder="t('请粘贴目标岗位 JD')"
              :disabled="actionPending"
            />
          </el-form-item>
          <el-button
            native-type="submit"
            type="primary"
            class="full-button"
            :loading="starting"
            :disabled="actionPending || overviewLoading || parsedResumes.length === 0"
          >
            {{ t('开始新的模拟面试') }}
          </el-button>
        </el-form>

        <el-divider />
        <h3>{{ t('历史会话') }}</h3>
        <el-empty
          v-if="!overviewLoading && !overviewError && sessions.length === 0"
          :image-size="72"
          :description="t('暂无历史会话')"
        />
        <div v-else class="session-list">
          <button
            v-for="session in sessions"
            :key="session.id"
            type="button"
            :disabled="actionPending || overviewLoading"
            @click="openSession(session.id)"
          >
            <span>#{{ session.id }} · {{ session.status }}</span>
            <b v-if="openingSessionId === session.id">{{ t('加载中…') }}</b>
            <b v-else>{{ t('{score} 分', { score: session.overallScore ?? '--' }) }}</b>
          </button>
        </div>
      </aside>

      <main v-loading="openingSessionId !== null" class="content-card compact-card interview-stage">
        <el-empty v-if="!active" :description="t('从左侧选择简历，开始一次模拟面试')" />
        <template v-else>
          <div class="stage-top">
            <div>
              <span class="eyebrow">SESSION #{{ active.id }}</span>
              <h2>
                {{
                  active.status === 'COMPLETED'
                    ? t('面试报告')
                    : t('第 {no} 题', { no: active.turns.length + 1 })
                }}
              </h2>
            </div>
            <el-tag :type="active.status === 'COMPLETED' ? 'success' : 'primary'">
              {{ active.status }}
            </el-tag>
          </div>

          <div v-if="active.status !== 'COMPLETED'" class="question-card">
            <span>{{ t('AI 面试官') }}</span>
            <p>{{ active.currentQuestion }}</p>
          </div>
          <template v-if="active.status !== 'COMPLETED'">
            <el-input
              v-model="answer"
              type="textarea"
              :rows="7"
              :maxlength="MAX_ANSWER_LENGTH"
              show-word-limit
              :disabled="actionPending"
              :placeholder="t('建议使用 STAR：背景、任务、行动、结果；尽量给出量化数据。')"
            />
            <div class="answer-actions">
              <el-button
                :loading="finishing"
                :disabled="actionPending || active.turns.length === 0"
                @click="finish"
              >
                {{ t('提前结束并生成总分') }}
              </el-button>
              <el-button
                type="primary"
                :loading="submitting"
                :disabled="actionPending || !answer.trim()"
                @click="submitAnswer"
              >
                {{ t('提交回答并获取追问') }}
              </el-button>
            </div>
          </template>

          <div v-else class="final-report">
            <div class="score-ring large">
              <strong>{{ active.overallScore ?? '--' }}</strong>
              <span>{{ t('综合评分') }}</span>
            </div>
            <div>
              <h3>{{ t('总结') }}</h3>
              <p>{{ active.summary }}</p>
              <p class="muted">{{ t('总分为各轮评分平均值，每轮反馈均已保存到 MySQL。') }}</p>
            </div>
          </div>

          <el-divider v-if="active.turns.length" content-position="left">
            {{ t('问答与评分记录') }}
          </el-divider>
          <div class="turn-list">
            <article v-for="turn in [...active.turns].reverse()" :key="turn.id">
              <div class="turn-head">
                <b>{{ t('第 {no} 轮', { no: turn.turnNo }) }}</b>
                <el-tag
                  :type="turn.score >= 80 ? 'success' : turn.score >= 60 ? 'warning' : 'danger'"
                >
                  {{ t('{score} 分', { score: turn.score }) }}
                </el-tag>
                <el-tag
                  effect="plain"
                  :type="turn.evaluationSource === 'DEEPSEEK' ? 'success' : 'info'"
                >
                  {{ turn.evaluationSource === 'DEEPSEEK' ? t('AI 评分') : t('规则估分') }}
                </el-tag>
              </div>
              <h4>{{ turn.question }}</h4>
              <p class="answer-text">{{ turn.answer }}</p>
              <p class="feedback">{{ turn.feedback }}</p>
              <div class="feedback-cols">
                <div>
                  <b>{{ t('做得好') }}</b>
                  <ul>
                    <li v-for="item in turn.strengths" :key="item">{{ item }}</li>
                  </ul>
                </div>
                <div>
                  <b>{{ t('可改进') }}</b>
                  <ul>
                    <li v-for="item in turn.improvements" :key="item">{{ item }}</li>
                  </ul>
                </div>
              </div>
            </article>
          </div>
        </template>
      </main>
    </div>
  </section>
</template>
