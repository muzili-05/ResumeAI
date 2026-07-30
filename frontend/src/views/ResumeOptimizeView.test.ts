import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type {
  AgentRunDetail,
  AgentStepDetail,
  AiJob,
  HumanConfirmation,
  ResumeDetail,
  ResumeOptimization,
} from '../api/types'
import { ApiBusinessError } from '../api/errors'
import { buildValidA2Artifacts, REDIS_EVIDENCE_ID } from '../test/agentEvidenceFixtures'
import { buildValidAgentExecutionTrace } from '../test/agentExecutionTraceFixtures'
import ResumeOptimizeView from './ResumeOptimizeView.vue'

const resumeApi = vi.hoisted(() => ({
  getResume: vi.fn(),
  createResumeOptimizationJob: vi.fn(),
  getAiJob: vi.fn(),
  retryAiJob: vi.fn(),
}))
const agentApi = vi.hoisted(() => ({
  getAgentRun: vi.fn(),
  getAgentArtifact: vi.fn(),
  getAgentExecutionTrace: vi.fn(),
  getHumanConfirmations: vi.fn(),
  answerHumanConfirmation: vi.fn(),
  cancelAgentRun: vi.fn(),
}))
const jobApi = vi.hoisted(() => ({ getImportedJob: vi.fn() }))
const routeState = vi.hoisted(() => ({ params: { id: '7' }, query: {} }))
const routerApi = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }))

vi.mock('../api/resume', () => resumeApi)
vi.mock('../api/agent', () => agentApi)
vi.mock('../api/job', () => jobApi)
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return {
    ...actual,
    useRoute: () => routeState,
    useRouter: () => routerApi,
  }
})

const FIXED_STEP_TYPES = [
  'VALIDATE_GOAL',
  'ANALYZE_JD',
  'EXTRACT_EVIDENCE',
  'ANALYZE_GAP',
  'REWRITE_RESUME',
  'FACT_CHECK',
  'GENERATE_REPORT',
] as const

const CONTROLLED_STEP_TYPES = [
  'VALIDATE_GOAL',
  'PLAN',
  'ANALYZE_JD',
  'EXTRACT_EVIDENCE',
  'ANALYZE_GAP',
  'REWRITE_RESUME',
  'FACT_CHECK',
  'GENERATE_REPORT',
] as const

const CONTROLLED_STEP_IDS: Record<string, number> = {
  VALIDATE_GOAL: 1_001,
  PLAN: 1_099,
  ANALYZE_JD: 1_002,
  EXTRACT_EVIDENCE: 1_003,
  ANALYZE_GAP: 1_004,
  REWRITE_RESUME: 1_005,
  FACT_CHECK: 1_006,
  GENERATE_REPORT: 1_007,
}

const CONTROLLED_ARTIFACT_IDS: Record<string, number> = {
  VALIDATE_GOAL: 2_001,
  PLAN: 2_099,
  ANALYZE_JD: 2_002,
  EXTRACT_EVIDENCE: 2_003,
  ANALYZE_GAP: 2_004,
  REWRITE_RESUME: 2_005,
  FACT_CHECK: 2_006,
  GENERATE_REPORT: 2_007,
}

const resume: ResumeDetail = {
  id: 7,
  originalFilename: 'java-resume.pdf',
  storedFilename: 'stored.pdf',
  extractedText: 'resume text',
  parsedProfile: JSON.stringify({
    professionalSummary: 'Java 后端开发实习生',
    skills: ['Java'],
    experiences: [],
    education: [],
    highlights: [],
    source: 'mock',
  }),
  status: 'PARSED',
  errorMessage: null,
  createdAt: '2026-07-15T10:00:00',
  updatedAt: '2026-07-15T10:00:00',
}

const optimization: ResumeOptimization = {
  score: 86,
  matchedSkills: ['Java'],
  missingSkills: ['Redis'],
  optimizedSummary: '突出 Java 后端项目经验。',
  rewrittenHighlights: [],
  suggestions: ['补充缓存场景说明'],
  source: 'mock',
}

function buildSteps(
  checkpointStepNo: number,
  failedStepNo: number | null = null,
): AgentStepDetail[] {
  return FIXED_STEP_TYPES.map((stepType, index) => {
    const stepNo = index + 1
    const failed = stepNo === failedStepNo
    const succeeded = stepNo <= checkpointStepNo
    return {
      id: 1_000 + stepNo,
      stepNo,
      stepType,
      status: failed ? 'FAILED' : succeeded ? 'SUCCEEDED' : 'PENDING',
      inputSummary: `步骤 ${stepNo} 输入`,
      outputSummary: succeeded ? `步骤 ${stepNo} 输出` : null,
      outputArtifactId: succeeded ? 2_000 + stepNo : null,
      attemptCount: failed ? 2 : succeeded ? 1 : 0,
      latencyMs: succeeded || failed ? stepNo * 10 : null,
      errorCode: failed ? 'AGENT_STEP_FAILED' : null,
      errorMessage: failed ? '差距分析工具返回非法结果' : null,
      startedAt: succeeded || failed ? '2026-07-28T12:00:00' : null,
      finishedAt: succeeded || failed ? '2026-07-28T12:00:01' : null,
    }
  })
}

function buildControlledSteps(
  checkpointStepNo: number,
  failedStepNo: number | null = null,
): AgentStepDetail[] {
  return CONTROLLED_STEP_TYPES.map((stepType, index) => {
    const stepNo = index + 1
    const failed = stepNo === failedStepNo
    const succeeded = stepNo <= checkpointStepNo
    return {
      id: CONTROLLED_STEP_IDS[stepType],
      stepNo,
      stepType,
      status: failed ? 'FAILED' : succeeded ? 'SUCCEEDED' : 'PENDING',
      inputSummary: `步骤 ${stepNo} 输入`,
      outputSummary: succeeded ? `步骤 ${stepNo} 输出` : null,
      outputArtifactId: succeeded ? CONTROLLED_ARTIFACT_IDS[stepType] : null,
      attemptCount: failed ? 2 : succeeded ? 1 : 0,
      latencyMs: succeeded || failed ? stepNo * 10 : null,
      errorCode: failed ? 'AGENT_STEP_FAILED' : null,
      errorMessage: failed ? '受控工具返回非法结果' : null,
      startedAt: succeeded || failed ? '2026-07-28T12:00:00' : null,
      finishedAt: succeeded || failed ? '2026-07-28T12:00:01' : null,
    }
  })
}

function buildRun(overrides: Partial<AgentRunDetail> = {}): AgentRunDetail {
  return {
    id: 201,
    aiJobId: 99,
    resumeId: 7,
    status: 'RUNNING',
    checkpointStepNo: 1,
    totalSteps: 7,
    errorCode: null,
    errorMessage: null,
    steps: buildSteps(1),
    ...overrides,
  }
}

function buildJob(overrides: Partial<AiJob> = {}): AiJob {
  return {
    id: 99,
    jobType: 'RESUME_OPTIMIZATION',
    resumeId: 7,
    agentRunId: 201,
    status: 'PENDING',
    result: null,
    resultSource: null,
    errorCode: null,
    errorMessage: null,
    retryCount: 0,
    latencyMs: null,
    createdAt: '2026-07-28T10:00:00',
    updatedAt: '2026-07-28T10:00:00',
    ...overrides,
  }
}

function buildWaitingRun(): AgentRunDetail {
  return buildRun({
    status: 'WAITING_HUMAN',
    checkpointStepNo: 6,
    totalSteps: 8,
    steps: buildControlledSteps(6).map((step) =>
      step.stepType === 'FACT_CHECK'
        ? {
            ...step,
            status: 'WAITING_HUMAN',
            attemptCount: 1,
            startedAt: '2026-07-30T12:00:00',
          }
        : step,
    ),
  })
}

function buildConfirmation(
  id: number,
  overrides: Partial<HumanConfirmation> = {},
): HumanConfirmation {
  return {
    id,
    runId: 201,
    stepId: CONTROLLED_STEP_IDS.FACT_CHECK,
    assessmentArtifactId: 2_106,
    claimId: `claim_${String(id).padStart(64, 'a')}`,
    claimType: id % 2 === 0 ? 'HIGHLIGHT' : 'SUMMARY',
    claimIndex: id - 41,
    claimText: id === 41 ? '使用 Kafka 构建高吞吐消息链路' : '将接口吞吐量提升到 10 万 QPS',
    claimTextSha256: 'b'.repeat(64),
    reasonCode: 'NO_SINGLE_EVIDENCE_COVERS_CLAIM',
    question: '该表述缺少简历原文证据，是否确认属实？',
    options: ['CONFIRM', 'REMOVE'],
    status: 'PENDING',
    version: 1,
    decision: null,
    answeredTime: null,
    createTime: '2026-07-30T12:00:00',
    updateTime: '2026-07-30T12:00:00',
    ...overrides,
  }
}

async function mountView() {
  const wrapper = mount(ResumeOptimizeView, { global: { plugins: [ElementPlus] } })
  await flushPromises()
  return wrapper
}

async function startOptimization(wrapper: Awaited<ReturnType<typeof mountView>>) {
  const button = wrapper.findAll('button').find((item) => item.text().includes('生成优化建议'))
  await button?.trigger('click')
  await flushPromises()
}

describe('ResumeOptimizeView', () => {
  beforeEach(() => {
    resumeApi.getResume.mockReset()
    resumeApi.createResumeOptimizationJob.mockReset()
    resumeApi.getAiJob.mockReset()
    resumeApi.retryAiJob.mockReset()
    agentApi.getAgentRun.mockReset()
    agentApi.getAgentArtifact.mockReset()
    agentApi.getAgentExecutionTrace.mockReset()
    agentApi.getHumanConfirmations.mockReset()
    agentApi.answerHumanConfirmation.mockReset()
    agentApi.cancelAgentRun.mockReset()
    jobApi.getImportedJob.mockReset()
    routerApi.push.mockReset()
    routerApi.replace.mockReset()
    routerApi.replace.mockResolvedValue(undefined)
    routeState.query = {}
    resumeApi.getResume.mockResolvedValue(resume)
    const artifacts = buildValidA2Artifacts()
    agentApi.getAgentArtifact.mockImplementation((_runId: number, artifactId: number) => {
      const byId = new Map([
        [artifacts.jdProfile.id, artifacts.jdProfile],
        [artifacts.evidenceSet.id, artifacts.evidenceSet],
        [artifacts.gapReport.id, artifacts.gapReport],
      ])
      return Promise.resolve(structuredClone(byId.get(artifactId)))
    })
    agentApi.getAgentExecutionTrace.mockResolvedValue(buildValidAgentExecutionTrace())
  })

  afterEach(() => vi.useRealTimers())

  it('按 stepNo 展示受约束工作流、执行轨迹和优化结果', async () => {
    resumeApi.createResumeOptimizationJob.mockResolvedValue(
      buildJob({
        status: 'SUCCEEDED',
        result: optimization,
        resultSource: 'mock',
        latencyMs: 20,
      }),
    )
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({
        status: 'SUCCEEDED',
        checkpointStepNo: 8,
        totalSteps: 8,
        steps: buildControlledSteps(8).reverse(),
      }),
    )
    const wrapper = await mountView()

    await startOptimization(wrapper)

    expect(resumeApi.createResumeOptimizationJob).toHaveBeenCalledWith(
      7,
      expect.objectContaining({ jobDescription: expect.any(String) }),
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(routerApi.replace).toHaveBeenCalledWith(
      expect.objectContaining({
        query: expect.objectContaining({ aiJobId: '99' }),
      }),
    )
    expect(agentApi.getAgentRun).toHaveBeenCalledWith(
      201,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(
      wrapper.findAll('[data-step-no]').map((item) => item.attributes('data-step-no')),
    ).toEqual(['1', '2', '3', '4', '5', '6', '7', '8'])
    expect(wrapper.text()).toContain('受约束 Agent 工作流')
    expect(wrapper.text()).toContain('第 1 步 · 校验目标')
    expect(wrapper.text()).toContain('第 2 步 · 生成受约束计划')
    expect(wrapper.text()).toContain('第 7 步 · 检查结果结构')
    expect(wrapper.text()).toContain('第 8 步 · 生成最终报告')
    expect(wrapper.text()).not.toContain('检查事实一致性')
    expect(wrapper.text()).toContain('JD 要求与证据追溯')
    expect(wrapper.text()).toContain('受约束计划与工具调用')
    expect(wrapper.text()).toContain('resume-draft-generator@1.0.0')
    expect(wrapper.text()).toContain(REDIS_EVIDENCE_ID)
    expect(wrapper.text()).toContain('UNKNOWN · 无法判断')
    expect(wrapper.text()).toContain('NEED_CONFIRMATION')
    expect(wrapper.text()).toContain('岗位匹配分')
    expect(wrapper.text()).toContain('未确认 / 待补强')
    wrapper.unmount()
  })

  it('刷新页面后通过 aiJobId 恢复等待确认的 Agent Run', async () => {
    routeState.query = { aiJobId: '99' }
    resumeApi.getAiJob.mockResolvedValue(buildJob({ status: 'WAITING_HUMAN' }))
    agentApi.getAgentRun.mockResolvedValue(buildWaitingRun())
    agentApi.getHumanConfirmations.mockResolvedValue({
      runId: 201,
      runStatus: 'WAITING_HUMAN',
      confirmations: [buildConfirmation(41)],
    })

    const wrapper = await mountView()

    expect(resumeApi.getAiJob).toHaveBeenCalledWith(
      99,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(agentApi.getHumanConfirmations).toHaveBeenCalled()
    expect(wrapper.text()).toContain('正在等待人工确认')
    expect(wrapper.text()).toContain('请确认缺少简历证据的表述')
    wrapper.unmount()
  })

  it('每次轮询 AI Job 后同步刷新 Agent Run，终态停止', async () => {
    vi.useFakeTimers()
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    resumeApi.getAiJob.mockResolvedValue(
      buildJob({
        status: 'SUCCEEDED',
        result: optimization,
        resultSource: 'mock',
      }),
    )
    agentApi.getAgentRun.mockResolvedValueOnce(buildRun()).mockResolvedValueOnce(
      buildRun({
        status: 'SUCCEEDED',
        checkpointStepNo: 7,
        steps: buildSteps(7),
      }),
    )
    const wrapper = await mountView()
    await startOptimization(wrapper)

    await vi.advanceTimersByTimeAsync(1_200)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(5_000)

    expect(resumeApi.getAiJob).toHaveBeenCalledTimes(1)
    expect(agentApi.getAgentRun).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('已完成检查点 7 / 7')
    expect(wrapper.text()).toContain('岗位匹配分')
    wrapper.unmount()
  })

  it('进入人工确认状态后停止轮询并展示服务端冻结的 Claim', async () => {
    vi.useFakeTimers()
    const confirmation = buildConfirmation(41)
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob({ status: 'WAITING_HUMAN' }))
    agentApi.getAgentRun.mockResolvedValue(buildWaitingRun())
    agentApi.getHumanConfirmations.mockResolvedValue({
      runId: 201,
      runStatus: 'WAITING_HUMAN',
      confirmations: [confirmation],
    })
    const wrapper = await mountView()

    await startOptimization(wrapper)
    await vi.advanceTimersByTimeAsync(5_000)

    expect(agentApi.getHumanConfirmations).toHaveBeenCalledWith(
      201,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(resumeApi.getAiJob).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请确认缺少简历证据的表述')
    expect(wrapper.text()).toContain(confirmation.claimText)
    expect(wrapper.text()).toContain(confirmation.reasonCode)
    expect(wrapper.text()).toContain('确认属实')
    expect(wrapper.text()).toContain('删除该内容')
    expect(
      wrapper
        .findAll('button')
        .find((item) => item.text().includes('生成优化建议'))
        ?.attributes(),
    ).toHaveProperty('disabled')
    wrapper.unmount()
  })

  it('逐项提交服务端版本，最后一项完成后恢复任务轮询', async () => {
    const first = buildConfirmation(41)
    const second = buildConfirmation(42)
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob({ status: 'WAITING_HUMAN' }))
    resumeApi.getAiJob.mockResolvedValue(
      buildJob({ status: 'SUCCEEDED', result: optimization, resultSource: 'mock' }),
    )
    agentApi.getAgentRun.mockResolvedValueOnce(buildWaitingRun()).mockResolvedValueOnce(
      buildRun({
        status: 'SUCCEEDED',
        checkpointStepNo: 8,
        totalSteps: 8,
        steps: buildControlledSteps(8),
      }),
    )
    agentApi.getHumanConfirmations.mockResolvedValue({
      runId: 201,
      runStatus: 'WAITING_HUMAN',
      confirmations: [first, second],
    })
    agentApi.answerHumanConfirmation.mockImplementation(
      (_runId: number, confirmationId: number) => {
        const source = confirmationId === first.id ? first : second
        const decision = confirmationId === first.id ? 'CONFIRM' : 'REMOVE'
        return Promise.resolve({
          confirmation: {
            ...source,
            status: 'ANSWERED',
            version: 2,
            decision,
            answeredTime: '2026-07-30T12:01:00',
          },
          runStatus: confirmationId === first.id ? 'WAITING_HUMAN' : 'RUNNING',
          runResumed: confirmationId === second.id,
        })
      },
    )
    const wrapper = await mountView()
    await startOptimization(wrapper)

    const firstCard = wrapper.find(`[data-confirmation-id="${first.id}"]`)
    await firstCard
      .findAll('button')
      .find((item) => item.text().includes('确认属实'))
      ?.trigger('click')
    await flushPromises()

    expect(agentApi.answerHumanConfirmation).toHaveBeenNthCalledWith(
      1,
      201,
      first.id,
      { confirmationVersion: 1, decision: 'CONFIRM' },
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(wrapper.text()).toContain('已确认属实')
    expect(resumeApi.getAiJob).not.toHaveBeenCalled()

    const secondCard = wrapper.find(`[data-confirmation-id="${second.id}"]`)
    await secondCard
      .findAll('button')
      .find((item) => item.text().includes('删除该内容'))
      ?.trigger('click')
    await flushPromises()

    expect(agentApi.answerHumanConfirmation).toHaveBeenNthCalledWith(
      2,
      201,
      second.id,
      { confirmationVersion: 1, decision: 'REMOVE' },
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(resumeApi.getAiJob).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('岗位匹配分')
    expect(wrapper.text()).not.toContain('请确认缺少简历证据的表述')
    wrapper.unmount()
  })

  it('确认版本冲突时不覆盖服务端状态并重新读取最新版本', async () => {
    const original = buildConfirmation(41)
    const refreshed = buildConfirmation(41, { version: 2 })
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob({ status: 'WAITING_HUMAN' }))
    agentApi.getAgentRun.mockResolvedValue(buildWaitingRun())
    agentApi.getHumanConfirmations
      .mockResolvedValueOnce({
        runId: 201,
        runStatus: 'WAITING_HUMAN',
        confirmations: [original],
      })
      .mockResolvedValueOnce({
        runId: 201,
        runStatus: 'WAITING_HUMAN',
        confirmations: [refreshed],
      })
    agentApi.answerHumanConfirmation.mockRejectedValue(
      new ApiBusinessError('RESOURCE_STATE_CONFLICT', '确认项版本已变化'),
    )
    const wrapper = await mountView()
    await startOptimization(wrapper)

    await wrapper
      .find(`[data-confirmation-id="${original.id}"]`)
      .findAll('button')
      .find((item) => item.text().includes('确认属实'))
      ?.trigger('click')
    await flushPromises()

    expect(agentApi.answerHumanConfirmation).toHaveBeenCalledWith(
      201,
      original.id,
      { confirmationVersion: 1, decision: 'CONFIRM' },
      expect.any(Object),
    )
    expect(agentApi.getHumanConfirmations).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('版本 2')
    expect(resumeApi.getAiJob).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('历史 A2 Run 不请求不存在的 A3 执行轨迹', async () => {
    resumeApi.createResumeOptimizationJob.mockResolvedValue(
      buildJob({ status: 'SUCCEEDED', result: optimization }),
    )
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({ status: 'SUCCEEDED', checkpointStepNo: 7, steps: buildSteps(7) }),
    )
    const wrapper = await mountView()

    await startOptimization(wrapper)

    expect(agentApi.getAgentExecutionTrace).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('JD 要求与证据追溯')
    expect(wrapper.text()).not.toContain('受约束计划与工具调用')
    wrapper.unmount()
  })

  it('外层 AI Job 已取消时，即使 Run 详情短暂滞后也停止轮询', async () => {
    vi.useFakeTimers()
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    resumeApi.getAiJob.mockResolvedValue(buildJob({ status: 'CANCELLED' }))
    agentApi.getAgentRun.mockResolvedValue(buildRun())
    const wrapper = await mountView()
    await startOptimization(wrapper)

    await vi.advanceTimersByTimeAsync(1_200)
    await flushPromises()
    await vi.advanceTimersByTimeAsync(5_000)

    expect(resumeApi.getAiJob).toHaveBeenCalledTimes(1)
    expect(agentApi.getAgentRun).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('任务 #99 已取消')
    expect(wrapper.text()).not.toContain('取消运行')
    wrapper.unmount()
  })

  it('展示失败步骤编号、类型和安全错误信息', async () => {
    resumeApi.createResumeOptimizationJob.mockResolvedValue(
      buildJob({
        status: 'FAILED',
        errorCode: 'AGENT_RUN_FAILED',
        errorMessage: 'Agent 固定工作流执行失败',
      }),
    )
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({
        status: 'FAILED',
        checkpointStepNo: 3,
        errorCode: 'AGENT_STEP_FAILED',
        errorMessage: '第 4 步执行失败',
        steps: buildSteps(3, 4).reverse(),
      }),
    )
    const wrapper = await mountView()

    await startOptimization(wrapper)

    expect(wrapper.text()).toContain('第 4 步「分析能力差距」执行失败')
    expect(wrapper.text()).toContain('差距分析工具返回非法结果')
    expect(
      wrapper.findAll('[data-step-no]').map((item) => item.attributes('data-step-no')),
    ).toEqual(['1', '2', '3', '4', '5', '6', '7'])
    expect(wrapper.text()).toContain('重新执行')
    wrapper.unmount()
  })

  it('运行中可取消，取消后停止后续轮询', async () => {
    vi.useFakeTimers()
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    agentApi.getAgentRun.mockResolvedValue(buildRun())
    agentApi.cancelAgentRun.mockResolvedValue(
      buildRun({
        status: 'CANCELLED',
        checkpointStepNo: 1,
        steps: buildSteps(1).map((step) =>
          step.status === 'PENDING' ? { ...step, status: 'CANCELLED' as const } : step,
        ),
      }),
    )
    const wrapper = await mountView()
    await startOptimization(wrapper)

    const cancelButton = wrapper.findAll('button').find((item) => item.text().includes('取消运行'))
    await cancelButton?.trigger('click')
    await flushPromises()
    await vi.advanceTimersByTimeAsync(5_000)

    expect(agentApi.cancelAgentRun).toHaveBeenCalledWith(
      201,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(wrapper.text()).toContain('Agent Run #201 已取消')
    expect(wrapper.text()).not.toContain('取消运行')
    expect(resumeApi.getAiJob).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('第 4 步产物就绪后并行加载三份 Artifact，同一 Run 后续轮询不重复加载', async () => {
    vi.useFakeTimers()
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    resumeApi.getAiJob.mockResolvedValue(
      buildJob({
        status: 'SUCCEEDED',
        result: optimization,
        resultSource: 'mock',
      }),
    )
    agentApi.getAgentRun
      .mockResolvedValueOnce(
        buildRun({
          checkpointStepNo: 4,
          steps: buildSteps(4),
        }),
      )
      .mockResolvedValueOnce(
        buildRun({
          status: 'SUCCEEDED',
          checkpointStepNo: 7,
          steps: buildSteps(7),
        }),
      )
    const wrapper = await mountView()

    await startOptimization(wrapper)
    expect(agentApi.getAgentArtifact).toHaveBeenCalledTimes(3)
    expect(agentApi.getAgentArtifact).toHaveBeenCalledWith(
      201,
      2_002,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(agentApi.getAgentArtifact).toHaveBeenCalledWith(
      201,
      2_003,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(agentApi.getAgentArtifact).toHaveBeenCalledWith(
      201,
      2_004,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )

    await vi.advanceTimersByTimeAsync(1_200)
    await flushPromises()

    expect(agentApi.getAgentArtifact).toHaveBeenCalledTimes(3)
    expect(wrapper.text()).toContain('JD 要求与证据追溯')
    wrapper.unmount()
  })

  it('产物引用不可信时拒绝展示，但保留已完成的优化结果', async () => {
    const artifacts = buildValidA2Artifacts()
    artifacts.gapReport.content.data.findings[0].evidenceIds = [`ev_${'f'.repeat(64)}`]
    agentApi.getAgentArtifact.mockImplementation((_runId: number, artifactId: number) => {
      const byId = new Map([
        [artifacts.jdProfile.id, artifacts.jdProfile],
        [artifacts.evidenceSet.id, artifacts.evidenceSet],
        [artifacts.gapReport.id, artifacts.gapReport],
      ])
      return Promise.resolve(structuredClone(byId.get(artifactId)))
    })
    resumeApi.createResumeOptimizationJob.mockResolvedValue(
      buildJob({ status: 'SUCCEEDED', result: optimization }),
    )
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({ status: 'SUCCEEDED', checkpointStepNo: 7, steps: buildSteps(7) }),
    )
    const wrapper = await mountView()

    await startOptimization(wrapper)

    expect(wrapper.text()).toContain('岗位匹配分')
    expect(wrapper.text()).toContain('依据产物校验失败，已停止展示不可信内容')
    expect(wrapper.text()).not.toContain(`ev_${'f'.repeat(64)}`)
    expect(wrapper.text()).not.toContain('使用 Redis 缓存热点岗位数据')
    wrapper.unmount()
  })

  it('追溯失败后只在用户点击时重试，并在通过校验后展示', async () => {
    const valid = buildValidA2Artifacts()
    const invalid = buildValidA2Artifacts()
    invalid.gapReport.content.outputSchema = 'career-agent.untrusted-gap-report'
    let callCount = 0
    agentApi.getAgentArtifact.mockImplementation((_runId: number, artifactId: number) => {
      const source = Math.floor(callCount++ / 3) === 0 ? invalid : valid
      const byId = new Map([
        [source.jdProfile.id, source.jdProfile],
        [source.evidenceSet.id, source.evidenceSet],
        [source.gapReport.id, source.gapReport],
      ])
      return Promise.resolve(structuredClone(byId.get(artifactId)))
    })
    resumeApi.createResumeOptimizationJob.mockResolvedValue(
      buildJob({ status: 'SUCCEEDED', result: optimization }),
    )
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({ status: 'SUCCEEDED', checkpointStepNo: 7, steps: buildSteps(7) }),
    )
    const wrapper = await mountView()
    await startOptimization(wrapper)

    expect(agentApi.getAgentArtifact).toHaveBeenCalledTimes(3)
    expect(wrapper.text()).toContain('依据追溯暂不可用')

    const retryButton = wrapper
      .findAll('button')
      .find((item) => item.text().includes('重新加载依据'))
    await retryButton?.trigger('click')
    await flushPromises()

    expect(agentApi.getAgentArtifact).toHaveBeenCalledTimes(6)
    expect(wrapper.text()).toContain(REDIS_EVIDENCE_ID)
    expect(wrapper.text()).not.toContain('依据追溯暂不可用')
    wrapper.unmount()
  })

  it('页面卸载时取消仍在进行的 Artifact 请求', async () => {
    const signals: AbortSignal[] = []
    agentApi.getAgentArtifact.mockImplementation(
      (_runId: number, _artifactId: number, options: { signal: AbortSignal }) => {
        signals.push(options.signal)
        return new Promise(() => undefined)
      },
    )
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    agentApi.getAgentRun.mockResolvedValue(buildRun({ checkpointStepNo: 4, steps: buildSteps(4) }))
    const wrapper = await mountView()

    await startOptimization(wrapper)
    expect(signals).toHaveLength(3)
    expect(signals.every((signal) => !signal.aborted)).toBe(true)

    wrapper.unmount()

    expect(signals.every((signal) => signal.aborted)).toBe(true)
  })

  it('执行轨迹请求挂起时不阻塞 AI Job 状态轮询', async () => {
    vi.useFakeTimers()
    agentApi.getAgentExecutionTrace.mockImplementation(() => new Promise(() => undefined))
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    resumeApi.getAiJob.mockResolvedValue(
      buildJob({ status: 'SUCCEEDED', result: optimization, resultSource: 'mock' }),
    )
    agentApi.getAgentRun
      .mockResolvedValueOnce(
        buildRun({
          checkpointStepNo: 2,
          totalSteps: 8,
          steps: buildControlledSteps(2),
        }),
      )
      .mockResolvedValueOnce(
        buildRun({
          status: 'SUCCEEDED',
          checkpointStepNo: 8,
          totalSteps: 8,
          steps: buildControlledSteps(8),
        }),
      )
    const wrapper = await mountView()

    await startOptimization(wrapper)
    await vi.advanceTimersByTimeAsync(1_200)
    await flushPromises()

    expect(agentApi.getAgentExecutionTrace).toHaveBeenCalled()
    expect(resumeApi.getAiJob).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('岗位匹配分')
    wrapper.unmount()
  })

  it('执行轨迹契约不可信时失败关闭，但保留已校验的证据和优化结果', async () => {
    const invalid = buildValidAgentExecutionTrace()
    invalid.plan.nodes[0].toolName = 'runtime-exec'
    agentApi.getAgentExecutionTrace.mockResolvedValue(invalid)
    resumeApi.createResumeOptimizationJob.mockResolvedValue(
      buildJob({ status: 'SUCCEEDED', result: optimization }),
    )
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({
        status: 'SUCCEEDED',
        checkpointStepNo: 8,
        totalSteps: 8,
        steps: buildControlledSteps(8),
      }),
    )
    const wrapper = await mountView()

    await startOptimization(wrapper)

    expect(wrapper.text()).toContain('执行轨迹校验失败')
    expect(wrapper.text()).not.toContain('runtime-exec')
    expect(wrapper.text()).toContain('JD 要求与证据追溯')
    expect(wrapper.text()).toContain(REDIS_EVIDENCE_ID)
    expect(wrapper.text()).toContain('岗位匹配分')
    wrapper.unmount()
  })

  it('页面卸载时取消仍在进行的执行轨迹请求', async () => {
    let signal: AbortSignal | undefined
    agentApi.getAgentExecutionTrace.mockImplementation(
      (_runId: number, options: { signal: AbortSignal }) => {
        signal = options.signal
        return new Promise(() => undefined)
      },
    )
    resumeApi.createResumeOptimizationJob.mockResolvedValue(buildJob())
    agentApi.getAgentRun.mockResolvedValue(
      buildRun({
        checkpointStepNo: 2,
        totalSteps: 8,
        steps: buildControlledSteps(2),
      }),
    )
    const wrapper = await mountView()

    await startOptimization(wrapper)
    expect(signal?.aborted).toBe(false)
    wrapper.unmount()
    expect(signal?.aborted).toBe(true)
  })
})
