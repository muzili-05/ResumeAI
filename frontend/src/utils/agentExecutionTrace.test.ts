import { describe, expect, it } from 'vitest'
import {
  buildPendingAgentExecutionTrace,
  buildRejectedAgentExecutionTrace,
  buildValidA4AgentExecutionTrace,
  buildValidAgentExecutionTrace,
} from '../test/agentExecutionTraceFixtures'
import { AgentExecutionTraceContractError, parseAgentExecutionTrace } from './agentExecutionTrace'

describe('Agent execution trace contract', () => {
  it('接受六个白名单工具、合法 DAG、预算和调用审计', () => {
    const trace = parseAgentExecutionTrace(buildValidAgentExecutionTrace())

    expect(trace).toMatchObject({
      runId: 201,
      workflowVersion: 'career-controlled-v3',
      traceRevision: 6,
      plan: {
        status: 'ACCEPTED',
        plannerVersion: 'controlled-planner-v1',
        policyVersion: 'controlled-policy-v1',
      },
      budget: {
        usedToolCalls: 6,
        usedModelCalls: 1,
      },
    })
    expect(trace.plan.nodes.map((node) => node.toolName)).toEqual([
      'jd-analyzer',
      'resume-evidence-extractor',
      'gap-analyzer',
      'resume-draft-generator',
      'structure-fact-checker',
      'report-assembler',
    ])
  })

  it('接受 A4 事实门禁工具、人工恢复尝试和最终组装器', () => {
    const source = buildValidA4AgentExecutionTrace()
    const firstFactCall = source.calls.find((call) => call.planNodeId === 'fact-check')!
    source.calls.push({
      ...firstFactCall,
      id: 4_100,
      attemptNo: 2,
      inputHash: 'e'.repeat(64),
      outputHash: 'f'.repeat(64),
      resultArtifactId: 2_100,
    })
    source.budget.usedToolCalls += 1

    const trace = parseAgentExecutionTrace(source)

    expect(trace.workflowVersion).toBe('career-fact-human-v4')
    expect(trace.plan.nodes.map((node) => node.toolName)).toEqual([
      'jd-analyzer',
      'resume-evidence-extractor',
      'gap-analyzer',
      'resume-draft-generator',
      'evidence-fact-checker',
      'fact-gated-report-assembler',
    ])
    expect(trace.calls.filter((call) => call.planNodeId === 'fact-check')).toHaveLength(2)
  })

  it('拒绝在 A4 轨迹中混入 A3 旧事实检查工具', () => {
    const trace = buildValidA4AgentExecutionTrace()
    trace.plan.nodes[4] = buildValidAgentExecutionTrace().plan.nodes[4]

    expect(() => parseAgentExecutionTrace(trace)).toThrow(AgentExecutionTraceContractError)
  })

  it('接受服务端按冻结 Step 上限收紧后的有效节点策略', () => {
    const trace = buildValidAgentExecutionTrace()
    trace.budget.maxSteps = 64
    trace.budget.maxToolCalls = 128
    trace.budget.maxModelCalls = 32
    trace.budget.stepTimeoutMs = 20_000
    trace.budget.stepMaxAttempts = 1
    for (const node of trace.plan.nodes) {
      node.timeoutMs = Math.min(node.timeoutMs, trace.budget.stepTimeoutMs)
      node.maxAttempts = Math.min(node.maxAttempts, trace.budget.stepMaxAttempts)
    }

    const parsed = parseAgentExecutionTrace(trace)

    expect(parsed.plan.nodes.find((node) => node.nodeId === 'rewrite-resume')).toMatchObject({
      timeoutMs: 20_000,
      maxAttempts: 1,
    })
    expect(parsed.budget).toMatchObject({
      maxSteps: 64,
      maxToolCalls: 128,
      maxModelCalls: 32,
      stepTimeoutMs: 20_000,
      stepMaxAttempts: 1,
    })
  })

  it.each([
    ['顶层', (trace: object) => Reflect.set(trace, 'rawRequest', 'secret')],
    [
      '计划',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        Reflect.set(trace.plan, 'candidateJson', {}),
    ],
    [
      '预算',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        Reflect.set(trace.budget, 'inputTokens', 10),
    ],
    [
      '节点',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        Reflect.set(trace.plan.nodes[0], 'className', 'java.lang.Runtime'),
    ],
    [
      '调用',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        Reflect.set(trace.calls[0], 'requestJson', 'resume text'),
    ],
  ])('拒绝%s的额外字段，避免原始报文混入安全投影', (_label, mutate) => {
    const trace = buildValidAgentExecutionTrace()
    mutate(trace)

    expect(() => parseAgentExecutionTrace(trace)).toThrow(AgentExecutionTraceContractError)
  })

  it.each([
    [
      'workflowVersion',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        (trace.workflowVersion = 'career-untrusted-v9'),
    ],
    [
      'plannerVersion',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        (trace.plan.plannerVersion = 'untrusted-planner'),
    ],
    [
      'policyVersion',
      (trace: ReturnType<typeof buildValidAgentExecutionTrace>) =>
        (trace.plan.policyVersion = 'untrusted-policy'),
    ],
  ])('拒绝不受支持的 %s', (_field, mutate) => {
    const trace = buildValidAgentExecutionTrace()
    mutate(trace)

    expect(() => parseAgentExecutionTrace(trace)).toThrow(AgentExecutionTraceContractError)
  })

  it.each([
    ['toolName', 'runtime-exec'],
    ['toolVersion', '9.9.9'],
    ['inputSchema', 'career-agent.untrusted-input'],
    ['outputSchema', 'career-agent.untrusted-output'],
    ['schemaVersion', '2.0.0'],
    ['stepType', 'RUN_COMMAND'],
    ['artifactType', 'ARBITRARY_OUTPUT'],
  ] as const)('拒绝计划节点不可信的 %s', (field, value) => {
    const trace = buildValidAgentExecutionTrace()
    Reflect.set(trace.plan.nodes[0], field, value)

    expect(() => parseAgentExecutionTrace(trace)).toThrow(AgentExecutionTraceContractError)
  })

  it('拒绝自依赖、悬空依赖、向后依赖和循环依赖', () => {
    const self = buildValidAgentExecutionTrace()
    self.plan.nodes[0].dependsOn = [self.plan.nodes[0].nodeId]
    expect(() => parseAgentExecutionTrace(self)).toThrow('计划节点不能依赖自身')

    const dangling = buildValidAgentExecutionTrace()
    dangling.plan.nodes[2].dependsOn = ['missing-node']
    expect(() => parseAgentExecutionTrace(dangling)).toThrow('悬空、向后或循环依赖')

    const forward = buildValidAgentExecutionTrace()
    forward.plan.nodes[0].dependsOn = [forward.plan.nodes[5].nodeId]
    expect(() => parseAgentExecutionTrace(forward)).toThrow('悬空、向后或循环依赖')

    const cycle = buildValidAgentExecutionTrace()
    cycle.plan.nodes[1].dependsOn = [cycle.plan.nodes[2].nodeId]
    expect(() => parseAgentExecutionTrace(cycle)).toThrow('悬空、向后或循环依赖')
  })

  it('拒绝重复节点、步骤、工具和调用编号', () => {
    const duplicateNode = buildValidAgentExecutionTrace()
    duplicateNode.plan.nodes[1].nodeId = duplicateNode.plan.nodes[0].nodeId
    expect(() => parseAgentExecutionTrace(duplicateNode)).toThrow(AgentExecutionTraceContractError)

    const duplicateStep = buildValidAgentExecutionTrace()
    duplicateStep.plan.nodes[1].stepId = duplicateStep.plan.nodes[0].stepId
    expect(() => parseAgentExecutionTrace(duplicateStep)).toThrow('stepId 不能重复')

    const duplicateCall = buildValidAgentExecutionTrace()
    duplicateCall.calls[1].stepId = duplicateCall.calls[0].stepId
    expect(() => parseAgentExecutionTrace(duplicateCall)).toThrow('步骤尝试内 callNo 不能重复')
  })

  it('允许同一步骤在新的有限尝试中重新使用 callNo 1', () => {
    const trace = buildValidAgentExecutionTrace()
    const firstAttempt = trace.calls.find((call) => call.planNodeId === 'rewrite-resume')!
    firstAttempt.status = 'FAILED'
    firstAttempt.outputHash = null
    firstAttempt.resultArtifactId = null
    firstAttempt.resultSource = null
    firstAttempt.errorCode = 'TOOL_UPSTREAM_UNAVAILABLE'
    firstAttempt.retryable = true

    trace.calls.push({
      ...firstAttempt,
      id: 4_100,
      attemptNo: 2,
      status: 'SUCCEEDED',
      outputHash: 'f'.repeat(64),
      resultArtifactId: 2_100,
      resultSource: 'MODEL',
      errorCode: null,
      retryable: false,
    })
    trace.budget.usedToolCalls += 1
    trace.budget.usedModelCalls += 1

    const parsed = parseAgentExecutionTrace(trace)

    expect(parsed.calls.filter((call) => call.planNodeId === 'rewrite-resume')).toHaveLength(2)
  })

  it('拒绝缺少必选工具、错误顺序和非法重试策略', () => {
    const missing = buildValidAgentExecutionTrace()
    missing.plan.nodes.pop()
    expect(() => parseAgentExecutionTrace(missing)).toThrow('缺少必选业务工具')

    const wrongOrder = buildValidAgentExecutionTrace()
    ;[wrongOrder.plan.nodes[0], wrongOrder.plan.nodes[1]] = [
      wrongOrder.plan.nodes[1],
      wrongOrder.plan.nodes[0],
    ]
    expect(() => parseAgentExecutionTrace(wrongOrder)).toThrow(AgentExecutionTraceContractError)

    const excessiveRetry = buildValidAgentExecutionTrace()
    excessiveRetry.plan.nodes[0].maxAttempts = 2
    expect(() => parseAgentExecutionTrace(excessiveRetry)).toThrow('尝试次数或模型成本')

    const ignoresFrozenCap = buildValidAgentExecutionTrace()
    ignoresFrozenCap.budget.stepTimeoutMs = 20_000
    expect(() => parseAgentExecutionTrace(ignoresFrozenCap)).toThrow('尝试次数或模型成本')

    const wrongFailurePolicy = buildValidAgentExecutionTrace()
    Reflect.set(wrongFailurePolicy.plan.nodes[0], 'failurePolicy', 'IGNORE')
    expect(() => parseAgentExecutionTrace(wrongFailurePolicy)).toThrow('失败策略')
  })

  it('拒绝超过步骤、工具调用和模型调用预算', () => {
    const tooManySteps = buildValidAgentExecutionTrace()
    tooManySteps.budget.maxSteps = 5
    expect(() => parseAgentExecutionTrace(tooManySteps)).toThrow('计划步骤数超过执行预算')

    const tooManyCalls = buildValidAgentExecutionTrace()
    tooManyCalls.budget.maxToolCalls = 5
    expect(() => parseAgentExecutionTrace(tooManyCalls)).toThrow('已经超过服务端上限')

    const wrongCallCount = buildValidAgentExecutionTrace()
    wrongCallCount.budget.usedToolCalls = 5
    expect(() => parseAgentExecutionTrace(wrongCallCount)).toThrow('计数与审计明细不一致')

    const wrongModelCount = buildValidAgentExecutionTrace()
    wrongModelCount.budget.usedModelCalls = 0
    expect(() => parseAgentExecutionTrace(wrongModelCount)).toThrow('模型调用预算计数')
  })

  it('拒绝调用与计划节点、版本、模型成本或截止时间不一致', () => {
    const wrongNode = buildValidAgentExecutionTrace()
    wrongNode.calls[0].planNodeId = wrongNode.plan.nodes[1].nodeId
    expect(() => parseAgentExecutionTrace(wrongNode)).toThrow('绑定当前计划节点')

    const wrongSchema = buildValidAgentExecutionTrace()
    wrongSchema.calls[0].outputSchema = 'career-agent.untrusted'
    expect(() => parseAgentExecutionTrace(wrongSchema)).toThrow('受信任契约')

    const wrongCost = buildValidAgentExecutionTrace()
    wrongCost.calls[0].modelCallCost = 1
    wrongCost.budget.usedModelCalls = 2
    expect(() => parseAgentExecutionTrace(wrongCost)).toThrow('绑定当前计划节点')

    const lateDeadline = buildValidAgentExecutionTrace()
    lateDeadline.calls[0].deadlineAt = '2026-07-28T12:06:00'
    expect(() => parseAgentExecutionTrace(lateDeadline)).toThrow('截止时间超过 Run 预算')
  })

  it('拒绝不完整或互相矛盾的调用状态字段', () => {
    const successWithoutResult = buildValidAgentExecutionTrace()
    successWithoutResult.calls[0].outputHash = null
    expect(() => parseAgentExecutionTrace(successWithoutResult)).toThrow('成功调用缺少结果')

    const runningWithResult = buildValidAgentExecutionTrace()
    Reflect.set(runningWithResult.calls[0], 'status', 'RUNNING')
    expect(() => parseAgentExecutionTrace(runningWithResult)).toThrow('运行中调用')

    const failedWithoutCode = buildValidAgentExecutionTrace()
    const call = failedWithoutCode.calls[0]
    Reflect.set(call, 'status', 'FAILED')
    call.outputHash = null
    call.resultArtifactId = null
    call.resultSource = null
    call.errorCode = null
    expect(() => parseAgentExecutionTrace(failedWithoutCode)).toThrow('缺少安全错误码')
  })

  it('允许无调用的 PENDING/REJECTED 轨迹，拒绝未接受计划产生调用', () => {
    expect(parseAgentExecutionTrace(buildPendingAgentExecutionTrace()).plan.status).toBe('PENDING')
    expect(parseAgentExecutionTrace(buildRejectedAgentExecutionTrace()).plan.status).toBe(
      'REJECTED',
    )

    const rejectedWithCall = buildRejectedAgentExecutionTrace()
    rejectedWithCall.calls = buildValidAgentExecutionTrace().calls
    rejectedWithCall.budget.usedToolCalls = rejectedWithCall.calls.length
    rejectedWithCall.budget.usedModelCalls = 1
    expect(() => parseAgentExecutionTrace(rejectedWithCall)).toThrow('未接受的计划')
  })
})
