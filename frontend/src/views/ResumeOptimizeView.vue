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
import { getImportedJob } from '../api/job'
import { createResumeOptimizationJob, getAiJob, getResume, retryAiJob } from '../api/resume'
import type {
  AgentRunDetail,
  AgentRunStatus,
  AgentStepDetail,
  AgentStepStatus,
  AiJob,
  AiJobStatus,
  HumanConfirmation,
  HumanConfirmationDecision,
  ImportedJob,
  ResumeDetail,
  ResumeOptimization,
} from '../api/types'
import AgentEvidenceTracePanel from '../components/AgentEvidenceTracePanel.vue'
import AgentExecutionTracePanel from '../components/AgentExecutionTracePanel.vue'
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
const AGENT_STEP_LABELS: Record<string, string> = {
  VALIDATE_GOAL: '校验目标',
  PLAN: '生成受约束计划',
  ANALYZE_JD: '分析岗位 JD',
  EXTRACT_EVIDENCE: '提取简历证据',
  ANALYZE_GAP: '分析能力差距',
  REWRITE_RESUME: '生成改写建议',
  FACT_CHECK: '检查结果结构',
  GENERATE_REPORT: '生成最终报告',
}

const route = useRoute()
const router = useRouter()
const resume = ref<ResumeDetail | null>(null)
const optimization = ref<ResumeOptimization | null>(null)
const importedJob = ref<ImportedJob | null>(null)
const loading = ref(false)
const optimizing = ref(false)
const aiJob = ref<AiJob | null>(null)
const agentRun = ref<AgentRunDetail | null>(null)
const {
  trace: executionTrace,
  loading: executionTraceLoading,
  error: executionTraceError,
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
const sortedAgentSteps = computed(() =>
  agentRun.value ? [...agentRun.value.steps].sort((left, right) => left.stepNo - right.stepNo) : [],
)
const failedAgentStep = computed(
  () => sortedAgentSteps.value.find((step) => step.status === 'FAILED') ?? null,
)
const agentProgressPercentage = computed(() => {
  if (!agentRun.value || agentRun.value.totalSteps <= 0) return 0
  return Math.min(
    100,
    Math.round((agentRun.value.checkpointStepNo / agentRun.value.totalSteps) * 100),
  )
})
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
  if (aiJob.value?.status === 'CANCELLED') return `任务 #${aiJob.value.id} 已取消`
  if (agentRun.value?.status === 'CANCELLED') return `Agent Run #${agentRun.value.id} 已取消`
  if (taskFailed.value) {
    return (
      failedAgentStep.value?.errorMessage ||
      agentRun.value?.errorMessage ||
      aiJob.value?.errorMessage ||
      '优化任务执行失败'
    )
  }
  if (waitingForHuman.value) {
    return agentRun.value
      ? `Agent Run #${agentRun.value.id} 正在等待人工确认`
      : `任务 #${aiJob.value?.id} 正在等待人工确认`
  }
  if (agentRun.value) return `Agent Run #${agentRun.value.id} 正在执行固定工作流`
  return aiJob.value ? `任务 #${aiJob.value.id} 正在后台处理` : ''
})

async function loadImportedJob() {
  const jobId = Number(route.query.jobId)
  if (!Number.isSafeInteger(jobId) || jobId <= 0) return
  try {
    const job = await getImportedJob(jobId)
    if (unmounted) return
    importedJob.value = job
    jobDescription.value = job.jobDescription
  } catch (error: unknown) {
    if (!unmounted) ElMessage.warning(getErrorMessage(error, '导入的岗位 JD 加载失败'))
  }
}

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

function retryEvidenceTrace() {
  if (agentRun.value) void syncEvidenceTrace(agentRun.value, true)
}

function retryExecutionTrace() {
  if (agentRun.value) void syncExecutionTrace(agentRun.value.id, true)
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

function agentRunStatusLabel(status: AgentRunStatus) {
  const labels: Record<AgentRunStatus, string> = {
    CREATED: '已创建',
    RUNNING: '执行中',
    WAITING_HUMAN: '等待确认',
    SUCCEEDED: '已完成',
    FAILED: '失败',
    CANCELLED: '已取消',
  }
  return labels[status]
}

function agentRunStatusType(status: AgentRunStatus) {
  if (status === 'SUCCEEDED') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'CANCELLED' || status === 'WAITING_HUMAN') return 'warning'
  return 'primary'
}

function agentStepLabel(stepType: string) {
  return AGENT_STEP_LABELS[stepType] ?? stepType
}

function agentStepStatusLabel(status: AgentStepStatus) {
  const labels: Record<AgentStepStatus, string> = {
    PENDING: '等待执行',
    RUNNING: '执行中',
    RETRY_WAIT: '等待重试',
    WAITING_HUMAN: '等待确认',
    SUCCEEDED: '已完成',
    FAILED: '失败',
    CANCELLED: '已取消',
  }
  return labels[status]
}

function agentStepStatusType(status: AgentStepStatus) {
  if (status === 'SUCCEEDED') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'CANCELLED' || status === 'WAITING_HUMAN' || status === 'RETRY_WAIT')
    return 'warning'
  return status === 'RUNNING' ? 'primary' : 'info'
}

function agentStepTimestamp(status: AgentStepStatus, latencyMs: number | null) {
  if (status === 'SUCCEEDED' && latencyMs != null) return `耗时 ${latencyMs} ms`
  return agentStepStatusLabel(status)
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
  void loadImportedJob()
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
        <h1>JD 定向优化</h1>
        <p class="muted">根据目标岗位调整简历表达，不虚构不存在的经历。</p>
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
              <p class="muted">填写一个目标岗位 JD，即可生成对应的优化建议。</p>
              <p v-if="importedJob" class="muted">
                已导入：{{ importedJob.jobTitle
                }}{{ importedJob.companyName ? ` · ${importedJob.companyName}` : '' }}
              </p>
            </div>
            <el-button
              type="primary"
              :loading="optimizing"
              :disabled="waitingForHuman"
              @click="optimize"
              >生成优化建议</el-button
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
                  取消运行
                </el-button>
              </div>
            </template>
          </el-alert>

          <section
            v-if="agentRun"
            class="agent-run-timeline"
            aria-label="Agent 受约束工作流执行时间线"
          >
            <div class="agent-run-timeline__heading">
              <div>
                <span class="muted">Agent Run #{{ agentRun.id }}</span>
                <h3>受约束 Agent 工作流</h3>
                <p class="muted">
                  已完成检查点 {{ agentRun.checkpointStepNo }} / {{ agentRun.totalSteps }}
                </p>
              </div>
              <el-tag :type="agentRunStatusType(agentRun.status)">
                {{ agentRunStatusLabel(agentRun.status) }}
              </el-tag>
            </div>
            <el-progress
              :percentage="agentProgressPercentage"
              :status="agentRun.status === 'FAILED' ? 'exception' : undefined"
            />
            <el-timeline class="agent-step-list">
              <el-timeline-item
                v-for="step in sortedAgentSteps"
                :key="step.id"
                :type="agentStepStatusType(step.status)"
                :timestamp="agentStepTimestamp(step.status, step.latencyMs)"
                placement="top"
              >
                <article class="agent-step-card" :data-step-no="step.stepNo">
                  <div class="agent-step-card__title">
                    <b>第 {{ step.stepNo }} 步 · {{ agentStepLabel(step.stepType) }}</b>
                    <el-tag :type="agentStepStatusType(step.status)" size="small">
                      {{ agentStepStatusLabel(step.status) }}
                    </el-tag>
                  </div>
                  <p v-if="step.inputSummary">
                    <span>输入摘要</span>
                    {{ step.inputSummary }}
                  </p>
                  <p v-if="step.outputSummary">
                    <span>输出摘要</span>
                    {{ step.outputSummary }}
                  </p>
                  <p v-if="step.attemptCount > 1" class="muted">
                    已尝试 {{ step.attemptCount }} 次
                  </p>
                </article>
              </el-timeline-item>
            </el-timeline>
            <el-alert
              v-if="failedAgentStep"
              :title="`第 ${failedAgentStep.stepNo} 步「${agentStepLabel(
                failedAgentStep.stepType,
              )}」执行失败`"
              :description="
                failedAgentStep.errorMessage ||
                agentRun.errorMessage ||
                failedAgentStep.errorCode ||
                agentRun.errorCode ||
                '请稍后重新执行'
              "
              type="error"
              :closable="false"
              show-icon
            />
          </section>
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

        <AgentExecutionTracePanel
          v-if="executionTrace || executionTraceLoading || executionTraceError"
          :trace="executionTrace"
          :loading="executionTraceLoading"
          :error="executionTraceError"
          @retry="retryExecutionTrace"
        />

        <AgentEvidenceTracePanel
          v-if="evidenceTrace || evidenceTraceLoading || evidenceTraceError"
          :trace="evidenceTrace"
          :loading="evidenceTraceLoading"
          :error="evidenceTraceError"
          @retry="retryEvidenceTrace"
        />

        <section v-if="optimization" class="content-card compact-card optimization-result-card">
          <div class="optimization-grid">
            <div class="score-ring">
              <strong>{{ optimization.score }}</strong>
              <span>岗位匹配分</span>
            </div>
            <div>
              <div class="source-line">
                <el-tag size="small">{{ optimization.source }}</el-tag
                ><span>结果来源</span>
              </div>
              <h2>优化后的职业摘要</h2>
              <p>{{ optimization.optimizedSummary }}</p>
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
