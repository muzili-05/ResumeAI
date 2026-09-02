<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowLeft } from '@element-plus/icons-vue'
import { useRoute, useRouter } from 'vue-router'
import {
  answerHumanConfirmation,
  cancelAgentRun,
  getAgentArtifact,
  getAgentRun,
  getHumanConfirmations,
} from '../api/agent'
import { getErrorCode, getErrorMessage } from '../api/errors'
import { createResumeOptimizationJob, getAiJob, getResume, retryAiJob } from '../api/resume'
import type {
  AgentRunDetail,
  AgentRunStatus,
  AgentStepDetail,
  AiJob,
  AiJobStatus,
  HumanConfirmation,
  HumanConfirmationDecision,
  ResumeDetail,
  ResumeOptimization,
} from '../api/types'
import HumanConfirmationPanel from '../components/HumanConfirmationPanel.vue'
import { useAgentExecutionTrace } from '../composables/useAgentExecutionTrace'
import { parseResumeProfile } from '../utils/resume'
import {
  A2_ARTIFACT_CONTRACTS,
  AgentEvidenceContractError,
  parseAgentEvidenceTrace,
  type AgentEvidenceTrace,
  type TraceArtifactBundle,
} from '../utils/agentEvidence'
import {
  HumanConfirmationContractError,
  parseHumanConfirmationAnswer,
  parseHumanConfirmationList,
} from '../utils/humanConfirmation'
import { ROUTE_NAMES } from '../router'

const MAX_JOB_DESCRIPTION_LENGTH = 20_000
const TERMINAL_AGENT_RUN_STATUSES = new Set<AgentRunStatus>(['SUCCEEDED', 'FAILED', 'CANCELLED'])
const TERMINAL_AI_JOB_STATUSES = new Set<AiJobStatus>(['SUCCEEDED', 'FAILED', 'CANCELLED'])
const route = useRoute()
const router = useRouter()
const resume = ref<ResumeDetail | null>(null)
const optimization = ref<ResumeOptimization | null>(null)
const loading = ref(false)
const optimizing = ref(false)
const aiJob = ref<AiJob | null>(null)
const agentRun = ref<AgentRunDetail | null>(null)
const {
  sync: syncExecutionTrace,
  reset: resetExecutionTrace,
  dispose: disposeExecutionTrace,
} = useAgentExecutionTrace(() => agentRun.value?.id ?? null)
const evidenceTrace = ref<AgentEvidenceTrace | null>(null)
const evidenceTraceLoading = ref(false)
const evidenceTraceError = ref('')
const humanConfirmations = ref<HumanConfirmation[]>([])
const humanConfirmationsLoading = ref(false)
const humanConfirmationSubmittingId = ref<number | null>(null)
const humanConfirmationError = ref('')
const cancellingAgentRun = ref(false)
const loadError = ref('')
const jobDescription = ref(
  'Java 后端工程师，熟悉 Spring Boot、MySQL、Redis、Docker，有微服务项目经验。',
)

let loadController: AbortController | undefined
let optimizeController: AbortController | undefined
let latestLoadRequest = 0
let unmounted = false
let pollTimer: ReturnType<typeof setTimeout> | undefined
let pollAttempts = 0
let evidenceTraceController: AbortController | undefined
let evidenceTraceRequest: Promise<void> | undefined
let evidenceTraceRequestKey = ''
let evidenceTraceLoadedKey = ''
let evidenceTraceFailedKey = ''
let humanConfirmationController: AbortController | undefined
let humanConfirmationAnswerController: AbortController | undefined

const MAX_POLL_ATTEMPTS = 100
const POLL_INTERVAL_MS = 1200

const resumeId = computed(() => Number(route.params.id))
const validResumeId = computed(() => Number.isSafeInteger(resumeId.value) && resumeId.value > 0)
const profile = computed(() => parseResumeProfile(resume.value?.parsedProfile))
const canOptimize = computed(() => resume.value?.status === 'PARSED' && Boolean(profile.value))
const canCancelAgentRun = computed(
  () =>
    Boolean(agentRun.value) &&
    !TERMINAL_AGENT_RUN_STATUSES.has(agentRun.value!.status) &&
    aiJob.value?.status !== 'CANCELLED' &&
    humanConfirmationSubmittingId.value === null &&
    !cancellingAgentRun.value,
)
const taskFailed = computed(
  () => aiJob.value?.status === 'FAILED' || agentRun.value?.status === 'FAILED',
)
const waitingForHuman = computed(
  () => aiJob.value?.status === 'WAITING_HUMAN' || agentRun.value?.status === 'WAITING_HUMAN',
)
const showHumanConfirmations = computed(
  () =>
    waitingForHuman.value ||
    humanConfirmationsLoading.value ||
    Boolean(humanConfirmationError.value) ||
    humanConfirmations.value.length > 0,
)
const taskAlertType = computed(() => {
  if (taskFailed.value) return 'error'
  if (agentRun.value?.status === 'CANCELLED' || aiJob.value?.status === 'CANCELLED')
    return 'warning'
  if (waitingForHuman.value) return 'warning'
  return 'info'
})
const taskStatusTitle = computed(() => {
  if (aiJob.value?.status === 'CANCELLED' || agentRun.value?.status === 'CANCELLED') {
    return '匹配分析已取消'
  }
  if (taskFailed.value) return '匹配分析失败，请稍后重新执行'
  if (waitingForHuman.value) return '需要你确认部分简历信息后才能生成最终结果'
  return aiJob.value ? '正在分析简历与岗位的匹配情况，请稍候' : ''
})

async function restoreAiJob() {
  const jobId = Number(route.query.aiJobId)
  if (!Number.isSafeInteger(jobId) || jobId <= 0 || !validResumeId.value) return

  const controller = new AbortController()
  optimizeController = controller
  optimizing.value = true
  pollAttempts = 0
  try {
    const job = await getAiJob(jobId, { signal: controller.signal })
    if (controller.signal.aborted || unmounted) return
    if (job.resumeId !== resumeId.value) {
      throw new Error('AI Job 与当前简历不一致')
    }
    await handleJob(job, controller)
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      optimizing.value = false
      optimizeController = undefined
      ElMessage.warning(getErrorMessage(error, '历史优化任务恢复失败，请重新发起'))
    }
  }
}

async function loadResume() {
  stopJobPolling()
  resetEvidenceTrace()
  resetExecutionTrace()
  resetHumanConfirmations()
  aiJob.value = null
  agentRun.value = null
  cancellingAgentRun.value = false
  if (!validResumeId.value) {
    loadError.value = '简历编号无效，请从简历列表重新进入。'
    resume.value = null
    return
  }

  const requestId = ++latestLoadRequest
  loadController?.abort()
  const controller = new AbortController()
  loadController = controller
  loading.value = true
  loadError.value = ''
  optimization.value = null

  try {
    const result = await getResume(resumeId.value, { signal: controller.signal })
    if (unmounted || requestId !== latestLoadRequest) return
    resume.value = result
  } catch (error: unknown) {
    if (controller.signal.aborted || unmounted || requestId !== latestLoadRequest) return
    loadError.value = getErrorMessage(error, '简历详情加载失败，请稍后重试')
  } finally {
    if (requestId === latestLoadRequest) {
      if (loadController === controller) loadController = undefined
      loading.value = false
    }
  }
}

function goToDetail() {
  if (validResumeId.value) {
    void router.push({ name: ROUTE_NAMES.RESUME_DETAIL, params: { id: resumeId.value } })
    return
  }
  void router.push({ name: ROUTE_NAMES.RESUMES })
}

async function optimize() {
  if (waitingForHuman.value) {
    ElMessage.warning('请先处理当前 Agent Run 的人工确认项')
    return
  }
  if (!canOptimize.value || !resume.value) {
    ElMessage.warning('请等待简历解析完成后再进行 JD 优化')
    return
  }

  const normalizedJobDescription = jobDescription.value.trim()
  if (!normalizedJobDescription) {
    ElMessage.warning('请输入岗位 JD')
    return
  }
  if (normalizedJobDescription.length > MAX_JOB_DESCRIPTION_LENGTH) {
    ElMessage.warning('岗位 JD 不能超过 20000 个字符')
    return
  }

  stopJobPolling()
  const controller = new AbortController()
  optimizeController = controller
  optimizing.value = true
  optimization.value = null
  aiJob.value = null
  agentRun.value = null
  resetEvidenceTrace()
  resetExecutionTrace()
  resetHumanConfirmations()
  cancellingAgentRun.value = false
  pollAttempts = 0
  try {
    const job = await createResumeOptimizationJob(
      resume.value.id,
      { jobDescription: normalizedJobDescription },
      { signal: controller.signal },
    )
    if (controller.signal.aborted || unmounted) return
    await router.replace({
      name: ROUTE_NAMES.RESUME_OPTIMIZE,
      params: { id: resume.value.id },
      query: { ...route.query, aiJobId: String(job.id) },
    })
    if (controller.signal.aborted || unmounted) return
    await handleJob(job, controller)
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      ElMessage.error(getErrorMessage(error, '优化失败，请稍后重试'))
      optimizing.value = false
      optimizeController = undefined
    }
  }
}

async function handleJob(job: AiJob, controller: AbortController) {
  aiJob.value = job
  const run = await syncAgentRun(job, controller)
  if (controller.signal.aborted || unmounted) return

  if (run?.status === 'CANCELLED' || job.status === 'CANCELLED') {
    optimizing.value = false
    optimizeController = undefined
    ElMessage.info(run?.status === 'CANCELLED' ? 'Agent Run 已取消' : '任务已取消')
    return
  }
  if (run?.status === 'FAILED') {
    optimizing.value = false
    optimizeController = undefined
    ElMessage.error(
      failedAgentStep.value?.errorMessage ||
        run.errorMessage ||
        job.errorMessage ||
        '优化任务执行失败',
    )
    return
  }
  if (run?.status === 'WAITING_HUMAN' || job.status === 'WAITING_HUMAN') {
    await enterHumanConfirmation(job, run)
    return
  }
  if (job.status === 'SUCCEEDED' && job.result) {
    optimization.value = job.result
    optimizing.value = false
    optimizeController = undefined
    ElMessage.success('岗位匹配分析完成')
    return
  }
  if (job.status === 'SUCCEEDED') {
    optimizing.value = false
    optimizeController = undefined
    ElMessage.error('任务已完成，但结果内容无效')
    return
  }
  if (job.status === 'FAILED') {
    optimizing.value = false
    optimizeController = undefined
    ElMessage.error(
      failedAgentStep.value?.errorMessage ||
        run?.errorMessage ||
        job.errorMessage ||
        '优化任务执行失败',
    )
    return
  }
  if (run?.status === 'SUCCEEDED') {
    optimizing.value = false
    optimizeController = undefined
    ElMessage.error('Agent Run 已完成，但外层任务结果尚不可用')
    return
  }
  schedulePoll(job.id, controller)
}

async function enterHumanConfirmation(job: AiJob, run: AgentRunDetail | null) {
  stopJobPolling()
  optimizing.value = false
  const runId = run?.id ?? job.agentRunId
  if (runId == null) {
    humanConfirmations.value = []
    humanConfirmationError.value = '任务进入人工确认状态，但服务端未返回 Agent Run 编号。'
    return
  }
  const runStatus = await loadHumanConfirmations(runId)
  if (runStatus !== null && runStatus !== 'WAITING_HUMAN') {
    await resumeCurrentJobPolling()
  }
}

async function loadHumanConfirmations(runId: number): Promise<AgentRunStatus | null> {
  humanConfirmationController?.abort()
  const controller = new AbortController()
  humanConfirmationController = controller
  humanConfirmationsLoading.value = true
  humanConfirmationError.value = ''
  try {
    const response = await getHumanConfirmations(runId, { signal: controller.signal })
    const result = parseHumanConfirmationList(response, runId)
    if (
      controller.signal.aborted ||
      unmounted ||
      (agentRun.value !== null && agentRun.value.id !== runId)
    )
      return null
    humanConfirmations.value = result.confirmations
    if (agentRun.value) {
      agentRun.value = { ...agentRun.value, status: result.runStatus }
    }
    if (result.runStatus === 'WAITING_HUMAN' && result.confirmations.length === 0) {
      humanConfirmationError.value = 'Agent Run 正在等待确认，但服务端未返回确认项。'
    }
    return result.runStatus
  } catch (error: unknown) {
    if (controller.signal.aborted || unmounted) return null
    humanConfirmations.value = []
    humanConfirmationError.value =
      error instanceof HumanConfirmationContractError
        ? '人工确认数据校验失败，已停止展示不可信内容。'
        : getErrorMessage(error, '人工确认项加载失败，请稍后重试')
    return null
  } finally {
    if (humanConfirmationController === controller) {
      humanConfirmationController = undefined
      humanConfirmationsLoading.value = false
    }
  }
}

async function refreshHumanConfirmations() {
  if (!agentRun.value) return
  const runStatus = await loadHumanConfirmations(agentRun.value.id)
  if (runStatus !== null && runStatus !== 'WAITING_HUMAN') {
    await resumeCurrentJobPolling()
  }
}

async function submitHumanConfirmation(
  confirmation: HumanConfirmation,
  decision: HumanConfirmationDecision,
) {
  if (
    humanConfirmationSubmittingId.value !== null ||
    confirmation.status !== 'PENDING' ||
    !confirmation.options.includes(decision)
  ) {
    return
  }

  humanConfirmationAnswerController?.abort()
  const controller = new AbortController()
  humanConfirmationAnswerController = controller
  humanConfirmationSubmittingId.value = confirmation.id
  humanConfirmationError.value = ''
  try {
    const response = await answerHumanConfirmation(
      confirmation.runId,
      confirmation.id,
      {
        confirmationVersion: confirmation.version,
        decision,
      },
      { signal: controller.signal },
    )
    const result = parseHumanConfirmationAnswer(
      response,
      confirmation.runId,
      confirmation.id,
      confirmation.version,
      decision,
    )
    if (controller.signal.aborted || unmounted) return
    humanConfirmations.value = humanConfirmations.value.map((item) =>
      item.id === result.confirmation.id ? result.confirmation : item,
    )
    if (agentRun.value?.id === confirmation.runId) {
      agentRun.value = { ...agentRun.value, status: result.runStatus }
    }
    if (result.runResumed || result.runStatus !== 'WAITING_HUMAN') {
      await resumeCurrentJobPolling()
      return
    }
    ElMessage.success(decision === 'CONFIRM' ? '已记录真实性确认' : '已记录删除决定')
  } catch (error: unknown) {
    if (controller.signal.aborted || unmounted) return
    if (getErrorCode(error) === 'RESOURCE_STATE_CONFLICT') {
      const runStatus = await loadHumanConfirmations(confirmation.runId)
      if (!unmounted) ElMessage.warning('确认项版本已变化，已刷新为服务端最新状态')
      if (runStatus !== null && runStatus !== 'WAITING_HUMAN') {
        await resumeCurrentJobPolling()
      }
      return
    }
    humanConfirmationError.value =
      error instanceof HumanConfirmationContractError
        ? '人工确认响应校验失败，已停止使用不可信结果。'
        : getErrorMessage(error, '人工确认提交失败，请稍后重试')
  } finally {
    if (humanConfirmationAnswerController === controller) {
      humanConfirmationAnswerController = undefined
      humanConfirmationSubmittingId.value = null
    }
  }
}

async function resumeCurrentJobPolling() {
  if (!aiJob.value || TERMINAL_AI_JOB_STATUSES.has(aiJob.value.status)) return
  humanConfirmations.value = []
  humanConfirmationError.value = ''
  const controller = new AbortController()
  optimizeController = controller
  optimizing.value = true
  pollAttempts = 0
  try {
    const job = await getAiJob(aiJob.value.id, { signal: controller.signal })
    if (controller.signal.aborted || unmounted) return
    await handleJob(job, controller)
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      optimizing.value = false
      optimizeController = undefined
      ElMessage.error(getErrorMessage(error, '任务恢复状态查询失败'))
    }
  }
}

async function syncAgentRun(
  job: AiJob,
  controller: AbortController,
): Promise<AgentRunDetail | null> {
  if (job.agentRunId == null) {
    agentRun.value = null
    return null
  }
  const run = await getAgentRun(job.agentRunId, { signal: controller.signal })
  if (!controller.signal.aborted && !unmounted) {
    agentRun.value = run
    void syncEvidenceTrace(run)
    if (run.steps.some((step) => step.stepType === 'PLAN')) {
      void syncExecutionTrace(run.id)
    } else {
      resetExecutionTrace()
    }
  }
  return run
}

async function syncEvidenceTrace(run: AgentRunDetail, force = false): Promise<void> {
  let steps: TraceSteps | null
  try {
    steps = resolveTraceSteps(run)
  } catch (error: unknown) {
    if (error instanceof AgentEvidenceContractError) {
      evidenceTrace.value = null
      evidenceTraceError.value = '依据产物校验失败，已停止展示不可信内容。'
    }
    return
  }
  if (!steps) return

  const key = [
    run.id,
    steps.jdProfile.outputArtifactId,
    steps.evidenceSet.outputArtifactId,
    steps.gapReport.outputArtifactId,
  ].join(':')
  if (!force && evidenceTraceLoadedKey === key && evidenceTrace.value) return
  if (!force && evidenceTraceFailedKey === key && evidenceTraceError.value) return
  if (!force && evidenceTraceRequestKey === key && evidenceTraceRequest) {
    await evidenceTraceRequest
    return
  }

  evidenceTraceController?.abort()
  const controller = new AbortController()
  evidenceTraceController = controller
  evidenceTraceRequestKey = key
  evidenceTraceFailedKey = ''
  evidenceTraceLoading.value = true
  evidenceTraceError.value = ''
  if (force || evidenceTraceLoadedKey !== key) evidenceTrace.value = null

  const request = loadEvidenceTrace(run, steps, controller, key)
  evidenceTraceRequest = request
  await request
}

async function loadEvidenceTrace(
  run: AgentRunDetail,
  steps: TraceSteps,
  controller: AbortController,
  key: string,
) {
  try {
    const [jdProfile, evidenceSet, gapReport] = await Promise.all([
      getAgentArtifact<unknown>(run.id, steps.jdProfile.outputArtifactId!, {
        signal: controller.signal,
      }),
      getAgentArtifact<unknown>(run.id, steps.evidenceSet.outputArtifactId!, {
        signal: controller.signal,
      }),
      getAgentArtifact<unknown>(run.id, steps.gapReport.outputArtifactId!, {
        signal: controller.signal,
      }),
    ])
    if (controller.signal.aborted || unmounted || agentRun.value?.id !== run.id) return

    const bundle: TraceArtifactBundle = {
      jdProfile: { step: steps.jdProfile, artifact: jdProfile },
      evidenceSet: { step: steps.evidenceSet, artifact: evidenceSet },
      gapReport: { step: steps.gapReport, artifact: gapReport },
    }
    evidenceTrace.value = parseAgentEvidenceTrace(run.id, run.resumeId, bundle)
    evidenceTraceLoadedKey = key
    evidenceTraceFailedKey = ''
  } catch (error: unknown) {
    if (controller.signal.aborted || unmounted) return
    evidenceTrace.value = null
    evidenceTraceLoadedKey = ''
    evidenceTraceFailedKey = key
    evidenceTraceError.value =
      error instanceof AgentEvidenceContractError
        ? '依据产物校验失败，已停止展示不可信内容。'
        : getErrorMessage(error, '依据追溯加载失败，请稍后重试。')
  } finally {
    if (evidenceTraceController === controller) {
      evidenceTraceController = undefined
      evidenceTraceRequest = undefined
      evidenceTraceRequestKey = ''
      evidenceTraceLoading.value = false
    }
  }
}

interface TraceSteps {
  jdProfile: AgentStepDetail
  evidenceSet: AgentStepDetail
  gapReport: AgentStepDetail
}

function resolveTraceSteps(run: AgentRunDetail): TraceSteps | null {
  const jdProfile = run.steps.find(
    (step) => step.stepType === A2_ARTIFACT_CONTRACTS.jdProfile.stepType,
  )
  const evidenceSet = run.steps.find(
    (step) => step.stepType === A2_ARTIFACT_CONTRACTS.evidenceSet.stepType,
  )
  const gapReport = run.steps.find(
    (step) => step.stepType === A2_ARTIFACT_CONTRACTS.gapReport.stepType,
  )
  const required = [jdProfile, evidenceSet, gapReport]
  if (required.some((step) => !step || step.status !== 'SUCCEEDED')) return null
  if (
    required.some(
      (step) =>
        !Number.isSafeInteger(step!.outputArtifactId) || Number(step!.outputArtifactId) <= 0,
    )
  ) {
    throw new AgentEvidenceContractError('成功步骤缺少合法的 outputArtifactId')
  }
  return {
    jdProfile: jdProfile!,
    evidenceSet: evidenceSet!,
    gapReport: gapReport!,
  }
}

function resetEvidenceTrace() {
  evidenceTraceController?.abort()
  evidenceTraceController = undefined
  evidenceTraceRequest = undefined
  evidenceTraceRequestKey = ''
  evidenceTraceLoadedKey = ''
  evidenceTraceFailedKey = ''
  evidenceTrace.value = null
  evidenceTraceLoading.value = false
  evidenceTraceError.value = ''
}

function schedulePoll(jobId: number, controller: AbortController) {
  if (unmounted || controller.signal.aborted) return
  if (waitingForHuman.value) return
  if (aiJob.value && TERMINAL_AI_JOB_STATUSES.has(aiJob.value.status)) return
  if (agentRun.value && TERMINAL_AGENT_RUN_STATUSES.has(agentRun.value.status)) return
  if (pollAttempts >= MAX_POLL_ATTEMPTS) {
    optimizing.value = false
    optimizeController = undefined
    ElMessage.warning('任务仍在处理中，可稍后再次点击查询相同任务')
    return
  }
  pollTimer = setTimeout(() => void pollJob(jobId, controller), POLL_INTERVAL_MS)
}

async function pollJob(jobId: number, controller: AbortController) {
  pollTimer = undefined
  pollAttempts += 1
  try {
    const job = await getAiJob(jobId, { signal: controller.signal })
    if (controller.signal.aborted || unmounted) return
    await handleJob(job, controller)
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      optimizing.value = false
      optimizeController = undefined
      ElMessage.error(getErrorMessage(error, '任务状态查询失败'))
    }
  }
}

async function retryFailedJob() {
  if (!aiJob.value || aiJob.value.status !== 'FAILED') return
  stopJobPolling()
  const controller = new AbortController()
  optimizeController = controller
  optimizing.value = true
  resetHumanConfirmations()
  pollAttempts = 0
  try {
    const job = await retryAiJob(aiJob.value.id, { signal: controller.signal })
    if (controller.signal.aborted || unmounted) return
    await handleJob(job, controller)
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      optimizing.value = false
      optimizeController = undefined
      ElMessage.error(getErrorMessage(error, '任务重试失败'))
    }
  }
}

async function cancelCurrentAgentRun() {
  if (!agentRun.value || !canCancelAgentRun.value) return

  const runId = agentRun.value.id
  stopJobPolling()
  const controller = new AbortController()
  optimizeController = controller
  cancellingAgentRun.value = true
  try {
    const cancelled = await cancelAgentRun(runId, { signal: controller.signal })
    if (controller.signal.aborted || unmounted) return
    agentRun.value = cancelled
    if (cancelled.steps.some((step) => step.stepType === 'PLAN')) {
      void syncExecutionTrace(cancelled.id, true)
    } else {
      resetExecutionTrace()
    }
    optimizing.value = false
    optimizeController = undefined
    resetHumanConfirmations()
    ElMessage.info('Agent Run 已取消')
  } catch (error: unknown) {
    if (!controller.signal.aborted && !unmounted) {
      ElMessage.error(getErrorMessage(error, '取消 Agent Run 失败'))
      if (aiJob.value && !TERMINAL_AGENT_RUN_STATUSES.has(agentRun.value.status)) {
        schedulePoll(aiJob.value.id, controller)
      }
    }
  } finally {
    cancellingAgentRun.value = false
  }
}

function stopJobPolling() {
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = undefined
  }
  optimizeController?.abort()
  optimizeController = undefined
}

function resetHumanConfirmations() {
  humanConfirmationController?.abort()
  humanConfirmationAnswerController?.abort()
  humanConfirmationController = undefined
  humanConfirmationAnswerController = undefined
  humanConfirmations.value = []
  humanConfirmationsLoading.value = false
  humanConfirmationSubmittingId.value = null
  humanConfirmationError.value = ''
}

watch(
  () => route.params.id,
  () => void loadResume(),
)

onMounted(() => {
  void loadResume()
  void restoreAiJob()
})
onBeforeUnmount(() => {
  unmounted = true
  loadController?.abort()
  resetEvidenceTrace()
  disposeExecutionTrace()
  resetHumanConfirmations()
  stopJobPolling()
})
</script>

<template>
  <section class="page-wrap">
    <header class="page-heading detail-heading">
      <div>
        <el-button :icon="ArrowLeft" text @click="goToDetail">返回解析详情</el-button>
        <span class="eyebrow">JOB MATCHING</span>
        <h1>简历与 JD 匹配分析</h1>
        <p class="muted">生成匹配评分、技能差距和优化建议；只依据简历证据，不虚构经历。</p>
      </div>
    </header>

    <el-alert
      v-if="loadError"
      :title="loadError"
      type="error"
      show-icon
      :closable="false"
      class="detail-alert"
    />
    <el-skeleton v-else-if="loading" :rows="7" animated />

    <template v-else-if="resume">
      <el-alert
        v-if="!canOptimize"
        title="当前简历尚不能进行 JD 优化"
        :description="
          resume.status === 'PROCESSING'
            ? '简历仍在解析中，请稍后回到详情页刷新状态。'
            : '请先检查简历解析结果。'
        "
        type="warning"
        :closable="false"
        show-icon
        class="detail-alert"
      >
        <template #default
          ><el-button type="primary" plain size="small" @click="goToDetail"
            >返回详情</el-button
          ></template
        >
      </el-alert>

      <template v-else>
        <section class="content-card compact-card optimization-input-card">
          <div class="card-title-row">
            <div>
              <span class="muted">当前简历</span>
              <h2>{{ resume.originalFilename }}</h2>
              <p class="muted">填写目标岗位 JD，即可生成匹配评分、技能差距和优化建议。</p>
            </div>
            <el-button
              type="primary"
              :loading="optimizing"
              :disabled="waitingForHuman"
              @click="optimize"
              >开始匹配分析</el-button
            >
          </div>
          <el-input
            v-model="jobDescription"
            type="textarea"
            :rows="8"
            :maxlength="MAX_JOB_DESCRIPTION_LENGTH"
            show-word-limit
            placeholder="粘贴目标岗位 JD"
          />
          <el-alert
            v-if="aiJob && aiJob.status !== 'SUCCEEDED'"
            :title="taskStatusTitle"
            :type="taskAlertType"
            :closable="false"
            show-icon
            class="detail-alert"
          >
            <template #default>
              <div class="agent-run-actions">
                <el-button
                  v-if="aiJob.status === 'FAILED'"
                  type="primary"
                  plain
                  size="small"
                  @click="retryFailedJob"
                >
                  重新执行
                </el-button>
                <el-button
                  v-if="canCancelAgentRun"
                  type="danger"
                  plain
                  size="small"
                  :loading="cancellingAgentRun"
                  @click="cancelCurrentAgentRun"
                >
                  取消分析
                </el-button>
              </div>
            </template>
          </el-alert>
        </section>

        <HumanConfirmationPanel
          v-if="showHumanConfirmations"
          :confirmations="humanConfirmations"
          :loading="humanConfirmationsLoading"
          :submitting-id="humanConfirmationSubmittingId"
          :error="humanConfirmationError"
          @answer="submitHumanConfirmation"
          @refresh="refreshHumanConfirmations"
        />

        <section v-if="optimization" class="content-card compact-card optimization-result-card">
          <span class="eyebrow">ANALYSIS RESULT</span>
          <h2>简历匹配分析结果</h2>
          <el-alert
            v-if="optimization.source === 'LOCAL_DEMO'"
            title="模型服务当前不可用，已返回本地规则分析结果"
            description="匹配分和技能差距仍可使用；建议稍后在模型恢复后重新分析，以获得更细致的表达优化。"
            type="warning"
            :closable="false"
            show-icon
            class="detail-alert"
          />
          <div class="optimization-grid">
            <div class="score-ring">
              <strong>{{ optimization.score }}</strong>
              <span>岗位匹配分</span>
            </div>
            <div>
              <h3>优化后的职业摘要</h3>
              <p>{{ optimization.optimizedSummary }}</p>
              <div v-if="optimization.rewrittenHighlights.length" class="result-highlights">
                <h3>建议采用的亮点表达</h3>
                <ul>
                  <li v-for="item in optimization.rewrittenHighlights" :key="item">
                    {{ item }}
                  </li>
                </ul>
              </div>
              <div class="match-row">
                <div>
                  <b>已匹配</b>
                  <div class="tag-cloud">
                    <el-tag v-for="item in optimization.matchedSkills" :key="item" type="success">{{
                      item
                    }}</el-tag>
                  </div>
                </div>
                <div>
                  <b>未确认 / 待补强</b>
                  <div class="tag-cloud">
                    <el-tag v-for="item in optimization.missingSkills" :key="item" type="warning">{{
                      item
                    }}</el-tag>
                  </div>
                  <p class="muted">
                    未在当前简历证据中确认，不等于用户一定不具备；请以依据追溯结果为准。
                  </p>
                </div>
              </div>
            </div>
            <div class="suggestion-list">
              <h3>可执行建议</h3>
              <ol>
                <li v-for="item in optimization.suggestions" :key="item">{{ item }}</li>
              </ol>
            </div>
          </div>
        </section>
      </template>
    </template>
  </section>
</template>
