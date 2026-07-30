import type {
  AgentExecutionBudget,
  AgentExecutionPlan,
  AgentExecutionTrace,
  AgentPlanNode,
  AgentPlanStatus,
  AgentToolCallStatus,
  AgentToolCallTrace,
} from '../api/types'

type JsonObject = Record<string, unknown>

interface AgentToolTraceContract {
  nodeId: string
  stepType: string
  artifactType: string
  toolName: string
  toolVersion: string
  inputSchema: string
  outputSchema: string
  schemaVersion: string
  dependsOn: readonly string[]
  timeoutMs: number
  maxAttempts: number
  modelCallCost: number
}

export const A3_TRACE_CONTRACT = {
  workflowVersion: 'career-controlled-v3',
  plannerVersion: 'controlled-planner-v1',
  policyVersion: 'controlled-policy-v1',
} as const

export const A4_TRACE_CONTRACT = {
  workflowVersion: 'career-fact-human-v4',
  plannerVersion: 'controlled-planner-v1',
  policyVersion: 'controlled-policy-v1',
} as const

export const A3_TOOL_TRACE_CONTRACTS = [
  {
    nodeId: 'analyze-jd',
    stepType: 'ANALYZE_JD',
    artifactType: 'JD_PROFILE',
    toolName: 'jd-analyzer',
    toolVersion: '1.0.0',
    inputSchema: 'career-agent.jd-analysis-input',
    outputSchema: 'career-agent.jd-profile',
    schemaVersion: '1.0.0',
    dependsOn: [],
    timeoutMs: 5_000,
    maxAttempts: 1,
    modelCallCost: 0,
  },
  {
    nodeId: 'extract-evidence',
    stepType: 'EXTRACT_EVIDENCE',
    artifactType: 'RESUME_EVIDENCE_SNAPSHOT',
    toolName: 'resume-evidence-extractor',
    toolVersion: '1.0.0',
    inputSchema: 'career-agent.resume-evidence-input',
    outputSchema: 'career-agent.resume-evidence-set',
    schemaVersion: '1.0.0',
    dependsOn: [],
    timeoutMs: 10_000,
    maxAttempts: 1,
    modelCallCost: 0,
  },
  {
    nodeId: 'analyze-gap',
    stepType: 'ANALYZE_GAP',
    artifactType: 'GAP_ANALYSIS',
    toolName: 'gap-analyzer',
    toolVersion: '1.0.0',
    inputSchema: 'career-agent.gap-analysis-input',
    outputSchema: 'career-agent.gap-report',
    schemaVersion: '1.0.0',
    dependsOn: ['analyze-jd', 'extract-evidence'],
    timeoutMs: 5_000,
    maxAttempts: 1,
    modelCallCost: 0,
  },
  {
    nodeId: 'rewrite-resume',
    stepType: 'REWRITE_RESUME',
    artifactType: 'REWRITE_DRAFT',
    toolName: 'resume-draft-generator',
    toolVersion: '1.0.0',
    inputSchema: 'career-agent.rewrite-draft-input',
    outputSchema: 'career-agent.rewrite-draft',
    schemaVersion: '1.0.0',
    dependsOn: ['analyze-gap'],
    timeoutMs: 45_000,
    maxAttempts: 2,
    modelCallCost: 1,
  },
  {
    nodeId: 'fact-check',
    stepType: 'FACT_CHECK',
    artifactType: 'FACT_CHECK_REPORT',
    toolName: 'structure-fact-checker',
    toolVersion: '1.0.0',
    inputSchema: 'career-agent.fact-check-input',
    outputSchema: 'career-agent.fact-check-report',
    schemaVersion: '1.0.0',
    dependsOn: ['analyze-gap', 'rewrite-resume'],
    timeoutMs: 5_000,
    maxAttempts: 1,
    modelCallCost: 0,
  },
  {
    nodeId: 'generate-report',
    stepType: 'GENERATE_REPORT',
    artifactType: 'FINAL_REPORT',
    toolName: 'report-assembler',
    toolVersion: '1.0.0',
    inputSchema: 'career-agent.report-assembly-input',
    outputSchema: 'career-agent.final-report',
    schemaVersion: '1.0.0',
    dependsOn: ['fact-check'],
    timeoutMs: 5_000,
    maxAttempts: 1,
    modelCallCost: 0,
  },
] as const satisfies readonly AgentToolTraceContract[]

export const A4_TOOL_TRACE_CONTRACTS = [
  ...A3_TOOL_TRACE_CONTRACTS.slice(0, 4),
  {
    nodeId: 'fact-check',
    stepType: 'FACT_CHECK',
    artifactType: 'FACT_CHECK_REPORT',
    toolName: 'evidence-fact-checker',
    toolVersion: '2.0.0',
    inputSchema: 'career-agent.evidence-fact-check-input',
    outputSchema: 'career-agent.evidence-fact-check-report',
    schemaVersion: '2.0.0',
    dependsOn: ['extract-evidence', 'analyze-gap', 'rewrite-resume'],
    timeoutMs: 5_000,
    maxAttempts: 2,
    modelCallCost: 0,
  },
  {
    nodeId: 'generate-report',
    stepType: 'GENERATE_REPORT',
    artifactType: 'FINAL_REPORT',
    toolName: 'fact-gated-report-assembler',
    toolVersion: '2.0.0',
    inputSchema: 'career-agent.fact-gated-report-input',
    outputSchema: 'career-agent.fact-gated-final-report',
    schemaVersion: '2.0.0',
    dependsOn: ['fact-check'],
    timeoutMs: 5_000,
    maxAttempts: 1,
    modelCallCost: 0,
  },
] as const satisfies readonly AgentToolTraceContract[]

export class AgentExecutionTraceContractError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'AgentExecutionTraceContractError'
  }
}

const ROOT_KEYS = ['runId', 'workflowVersion', 'traceRevision', 'plan', 'budget', 'calls'] as const
const PLAN_KEYS = [
  'artifactId',
  'planHash',
  'plannerVersion',
  'policyVersion',
  'status',
  'rejectionCode',
  'nodes',
] as const
const BUDGET_KEYS = [
  'maxSteps',
  'maxToolCalls',
  'usedToolCalls',
  'maxModelCalls',
  'usedModelCalls',
  'runTimeoutMs',
  'stepTimeoutMs',
  'stepMaxAttempts',
  'deadlineAt',
] as const
const NODE_KEYS = [
  'nodeId',
  'stepId',
  'stepNo',
  'stepType',
  'artifactType',
  'toolName',
  'toolVersion',
  'inputSchema',
  'outputSchema',
  'schemaVersion',
  'dependsOn',
  'timeoutMs',
  'maxAttempts',
  'modelCallCost',
  'failurePolicy',
] as const
const CALL_KEYS = [
  'id',
  'stepId',
  'stepNo',
  'stepType',
  'planNodeId',
  'attemptNo',
  'callNo',
  'toolName',
  'toolVersion',
  'inputSchema',
  'outputSchema',
  'schemaVersion',
  'status',
  'inputHash',
  'outputHash',
  'inputArtifactIds',
  'resultArtifactId',
  'modelCallCost',
  'resultSource',
  'latencyMs',
  'errorCode',
  'retryable',
  'startedAt',
  'deadlineAt',
  'finishedAt',
] as const

const PLAN_STATUSES = new Set<AgentPlanStatus>(['PENDING', 'ACCEPTED', 'REJECTED'])
const CALL_STATUSES = new Set<AgentToolCallStatus>([
  'RUNNING',
  'SUCCEEDED',
  'FAILED',
  'TIMED_OUT',
  'SUPERSEDED',
  'CANCELLED',
  'REJECTED',
])
const SHA_256_PATTERN = /^[a-f0-9]{64}$/
const SAFE_CODE_PATTERN = /^[A-Z][A-Z0-9_]{0,63}$/
const ISO_DATE_TIME_PATTERN =
  /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?(?:Z|[+-]\d{2}:\d{2})?$/
const MAX_PLAN_STEPS = 64
const MAX_TOOL_CALLS = 128
const MAX_MODEL_CALLS = 32
const MAX_RUN_TIMEOUT_MS = 86_400_000
const MAX_TIMEOUT_MS = 300_000
const MAX_ATTEMPTS = 8

export function parseAgentExecutionTrace(value: unknown): AgentExecutionTrace {
  const trace = readExactObject(value, '执行轨迹', ROOT_KEYS)
  const workflowVersion = readNonBlankString(trace, 'workflowVersion')
  const traceContract =
    workflowVersion === A3_TRACE_CONTRACT.workflowVersion
      ? A3_TRACE_CONTRACT
      : workflowVersion === A4_TRACE_CONTRACT.workflowVersion
        ? A4_TRACE_CONTRACT
        : fail('执行轨迹的工作流版本不受支持')
  const toolContracts =
    workflowVersion === A4_TRACE_CONTRACT.workflowVersion
      ? A4_TOOL_TRACE_CONTRACTS
      : A3_TOOL_TRACE_CONTRACTS
  const toolsByName = new Map<string, AgentToolTraceContract>(
    toolContracts.map((item) => [item.toolName, item]),
  )

  const plan = parsePlan(trace.plan, traceContract, toolsByName)
  const budget = parseBudget(trace.budget)
  const calls = readArray(trace, 'calls').map((item, index) => parseCall(item, index, toolsByName))
  const result: AgentExecutionTrace = {
    runId: readPositiveInteger(trace, 'runId'),
    workflowVersion,
    traceRevision: readIntegerInRange(trace, 'traceRevision', 0, Number.MAX_SAFE_INTEGER),
    plan,
    budget,
    calls,
  }

  validatePlan(result.plan, result.budget, toolContracts, toolsByName)
  validateCalls(result.plan, result.budget, result.calls, toolsByName)
  return result
}

function parsePlan(
  value: unknown,
  traceContract: typeof A3_TRACE_CONTRACT | typeof A4_TRACE_CONTRACT,
  toolsByName: ReadonlyMap<string, AgentToolTraceContract>,
): AgentExecutionPlan {
  const plan = readExactObject(value, '执行计划', PLAN_KEYS)
  const status = readEnum(plan, 'status', PLAN_STATUSES, '计划状态')
  const artifactId = readNullablePositiveInteger(plan, 'artifactId')
  const planHash = readNullablePattern(plan, 'planHash', SHA_256_PATTERN)
  const rejectionCode = readNullablePattern(plan, 'rejectionCode', SAFE_CODE_PATTERN)

  if (readNonBlankString(plan, 'plannerVersion') !== traceContract.plannerVersion) {
    fail('Planner 版本不受支持')
  }
  if (readNonBlankString(plan, 'policyVersion') !== traceContract.policyVersion) {
    fail('计划策略版本不受支持')
  }
  if (
    status === 'ACCEPTED' &&
    (artifactId === null || planHash === null || rejectionCode !== null)
  ) {
    fail('已接受计划缺少可信 Artifact 或包含拒绝原因')
  }
  if (
    status === 'PENDING' &&
    (artifactId !== null || planHash !== null || rejectionCode !== null)
  ) {
    fail('待生成计划不能提前绑定 Artifact、哈希或拒绝原因')
  }
  if (
    status === 'REJECTED' &&
    (artifactId !== null || planHash !== null || rejectionCode === null)
  ) {
    fail('被拒绝计划的状态字段不一致')
  }

  return {
    artifactId,
    planHash,
    plannerVersion: traceContract.plannerVersion,
    policyVersion: traceContract.policyVersion,
    status,
    rejectionCode,
    nodes: readArray(plan, 'nodes').map((item, index) => parseNode(item, index, toolsByName)),
  }
}

function parseBudget(value: unknown): AgentExecutionBudget {
  const budget = readExactObject(value, '执行预算', BUDGET_KEYS)
  return {
    maxSteps: readIntegerInRange(budget, 'maxSteps', 2, MAX_PLAN_STEPS),
    maxToolCalls: readIntegerInRange(budget, 'maxToolCalls', 0, MAX_TOOL_CALLS),
    usedToolCalls: readIntegerInRange(budget, 'usedToolCalls', 0, MAX_TOOL_CALLS),
    maxModelCalls: readIntegerInRange(budget, 'maxModelCalls', 0, MAX_MODEL_CALLS),
    usedModelCalls: readIntegerInRange(budget, 'usedModelCalls', 0, MAX_MODEL_CALLS),
    runTimeoutMs: readIntegerInRange(budget, 'runTimeoutMs', 1_000, MAX_RUN_TIMEOUT_MS),
    stepTimeoutMs: readIntegerInRange(budget, 'stepTimeoutMs', 1_000, MAX_TIMEOUT_MS),
    stepMaxAttempts: readIntegerInRange(budget, 'stepMaxAttempts', 1, MAX_ATTEMPTS),
    deadlineAt: readDateTime(budget, 'deadlineAt'),
  }
}

function parseNode(
  value: unknown,
  index: number,
  toolsByName: ReadonlyMap<string, AgentToolTraceContract>,
): AgentPlanNode {
  const node = readExactObject(value, `计划节点 ${index + 1}`, NODE_KEYS)
  const toolName = readNonBlankString(node, 'toolName')
  const contract = toolsByName.get(toolName)
  if (!contract) fail('计划包含未注册工具')

  assertContract(node, contract, `计划节点 ${index + 1}`)
  if (readNonBlankString(node, 'nodeId') !== contract.nodeId) {
    fail(`计划节点 ${index + 1} 的 nodeId 不符合受控策略`)
  }
  if (readNonBlankString(node, 'failurePolicy') !== 'RETRY_THEN_FAIL') {
    fail('计划包含不受支持的失败策略')
  }
  return {
    nodeId: contract.nodeId,
    stepId: readNullablePositiveInteger(node, 'stepId'),
    stepNo: readPositiveInteger(node, 'stepNo'),
    stepType: contract.stepType,
    artifactType: contract.artifactType,
    toolName: contract.toolName,
    toolVersion: contract.toolVersion,
    inputSchema: contract.inputSchema,
    outputSchema: contract.outputSchema,
    schemaVersion: contract.schemaVersion,
    dependsOn: readUniqueNonBlankStringArray(node, 'dependsOn'),
    timeoutMs: readIntegerInRange(node, 'timeoutMs', 1, MAX_TIMEOUT_MS),
    maxAttempts: readIntegerInRange(node, 'maxAttempts', 1, MAX_ATTEMPTS),
    modelCallCost: readIntegerInRange(node, 'modelCallCost', 0, 1),
    failurePolicy: 'RETRY_THEN_FAIL',
  }
}

function parseCall(
  value: unknown,
  index: number,
  toolsByName: ReadonlyMap<string, AgentToolTraceContract>,
): AgentToolCallTrace {
  const call = readExactObject(value, `工具调用 ${index + 1}`, CALL_KEYS)
  const toolName = readNonBlankString(call, 'toolName')
  const contract = toolsByName.get(toolName)
  if (!contract) fail('调用轨迹包含未注册工具')
  assertContract(call, contract, `工具调用 ${index + 1}`)

  const status = readEnum(call, 'status', CALL_STATUSES, '工具调用状态')
  const outputHash = readNullablePattern(call, 'outputHash', SHA_256_PATTERN)
  const resultArtifactId = readNullablePositiveInteger(call, 'resultArtifactId')
  const resultSource = readNullableNonBlankString(call, 'resultSource')
  const latencyMs = readNullableIntegerInRange(call, 'latencyMs', 0, Number.MAX_SAFE_INTEGER)
  const errorCode = readNullablePattern(call, 'errorCode', SAFE_CODE_PATTERN)
  const finishedAt = readNullableDateTime(call, 'finishedAt')

  if (
    status === 'SUCCEEDED' &&
    (outputHash === null ||
      resultArtifactId === null ||
      resultSource === null ||
      latencyMs === null ||
      errorCode !== null ||
      finishedAt === null)
  ) {
    fail('成功调用缺少结果审计字段或包含错误码')
  }
  if (
    status === 'RUNNING' &&
    (outputHash !== null ||
      resultArtifactId !== null ||
      resultSource !== null ||
      latencyMs !== null ||
      errorCode !== null ||
      finishedAt !== null)
  ) {
    fail('运行中调用不能提前包含结果或结束字段')
  }
  if (
    status !== 'RUNNING' &&
    status !== 'SUCCEEDED' &&
    (outputHash !== null ||
      resultArtifactId !== null ||
      resultSource !== null ||
      finishedAt === null)
  ) {
    fail('未成功的终态调用包含结果或缺少结束审计字段')
  }
  if (
    (status === 'FAILED' || status === 'TIMED_OUT' || status === 'REJECTED') &&
    latencyMs === null
  ) {
    fail('失败或拒绝的调用缺少耗时审计字段')
  }
  if (
    (status === 'FAILED' || status === 'TIMED_OUT' || status === 'REJECTED') &&
    errorCode === null
  ) {
    fail('失败或拒绝的调用缺少安全错误码')
  }

  return {
    id: readPositiveInteger(call, 'id'),
    stepId: readPositiveInteger(call, 'stepId'),
    stepNo: readPositiveInteger(call, 'stepNo'),
    stepType: contract.stepType,
    planNodeId: readNonBlankString(call, 'planNodeId'),
    attemptNo: readPositiveInteger(call, 'attemptNo'),
    callNo: readPositiveInteger(call, 'callNo'),
    toolName: contract.toolName,
    toolVersion: contract.toolVersion,
    inputSchema: contract.inputSchema,
    outputSchema: contract.outputSchema,
    schemaVersion: contract.schemaVersion,
    status,
    inputHash: readPattern(call, 'inputHash', SHA_256_PATTERN),
    outputHash,
    inputArtifactIds: readUniquePositiveIntegerArray(call, 'inputArtifactIds'),
    resultArtifactId,
    modelCallCost: readIntegerInRange(call, 'modelCallCost', 0, 1),
    resultSource,
    latencyMs,
    errorCode,
    retryable: readBoolean(call, 'retryable'),
    startedAt: readDateTime(call, 'startedAt'),
    deadlineAt: readDateTime(call, 'deadlineAt'),
    finishedAt,
  }
}

function validatePlan(
  plan: AgentExecutionPlan,
  budget: AgentExecutionBudget,
  toolContracts: readonly AgentToolTraceContract[],
  toolsByName: ReadonlyMap<string, AgentToolTraceContract>,
) {
  if (budget.usedToolCalls > budget.maxToolCalls || budget.usedModelCalls > budget.maxModelCalls) {
    fail('执行预算已经超过服务端上限')
  }
  if (plan.nodes.length + 2 > budget.maxSteps) fail('计划步骤数超过执行预算')
  if (plan.nodes.length > MAX_PLAN_STEPS) fail('计划步骤数超过前端安全上限')
  if (plan.status !== 'ACCEPTED') {
    if (plan.nodes.length !== 0) fail('未接受的计划不能下发可执行节点')
    return
  }
  if (plan.nodes.length !== toolContracts.length) {
    fail('已接受计划缺少必选业务工具')
  }

  ensureUnique(
    plan.nodes.map((item) => item.nodeId),
    '计划 nodeId',
  )
  ensureUnique(
    plan.nodes.map((item) => item.stepNo),
    '计划 stepNo',
  )
  ensureUnique(
    plan.nodes.map((item) => item.stepId),
    '计划 stepId',
  )
  ensureUnique(
    plan.nodes.map((item) => item.toolName),
    '计划工具',
  )
  if (plan.nodes.some((item) => item.stepId === null)) {
    fail('已接受计划存在未落库的步骤')
  }

  const expectedTools = toolContracts.map((item) => item.toolName)
  if (plan.nodes.some((item, index) => item.toolName !== expectedTools[index])) {
    fail('计划工具顺序不符合受控工作流')
  }
  const seenNodeIds = new Set<string>()
  let previousStepNo = 0
  for (const node of plan.nodes) {
    if (node.stepNo <= previousStepNo) fail('计划步骤编号必须严格递增')
    if (node.dependsOn.includes(node.nodeId)) fail('计划节点不能依赖自身')
    if (node.dependsOn.some((dependency) => !seenNodeIds.has(dependency))) {
      fail('计划包含悬空、向后或循环依赖')
    }
    seenNodeIds.add(node.nodeId)
    previousStepNo = node.stepNo
  }
  for (const node of plan.nodes) {
    const contract = toolsByName.get(node.toolName)!
    if (
      node.timeoutMs !== Math.min(contract.timeoutMs, budget.stepTimeoutMs) ||
      node.maxAttempts !== Math.min(contract.maxAttempts, budget.stepMaxAttempts) ||
      node.modelCallCost !== contract.modelCallCost
    ) {
      fail('计划节点的超时、尝试次数或模型成本不符合受控策略')
    }
    const requiredDependencies = new Set<string>(contract.dependsOn)
    if (
      node.dependsOn.length !== requiredDependencies.size ||
      node.dependsOn.some((dependency) => !requiredDependencies.has(dependency))
    ) {
      fail('计划节点依赖不符合受控策略')
    }
  }
}

function validateCalls(
  plan: AgentExecutionPlan,
  budget: AgentExecutionBudget,
  calls: AgentToolCallTrace[],
  toolsByName: ReadonlyMap<string, AgentToolTraceContract>,
) {
  if (calls.length > MAX_TOOL_CALLS || calls.length > budget.maxToolCalls) {
    fail('工具调用数量超过预算')
  }
  if (budget.usedToolCalls !== calls.length) {
    fail('工具调用预算计数与审计明细不一致')
  }
  const modelCallsUsed = calls.reduce((total, call) => total + call.modelCallCost, 0)
  if (budget.usedModelCalls !== modelCallsUsed || modelCallsUsed > budget.maxModelCalls) {
    fail('模型调用预算计数与审计明细不一致')
  }
  if (plan.status !== 'ACCEPTED' && calls.length > 0) {
    fail('未接受的计划不能产生业务工具调用')
  }

  ensureUnique(
    calls.map((item) => item.id),
    '工具调用 ID',
  )
  ensureUnique(
    calls.map((item) => `${item.stepId}:${item.attemptNo}:${item.callNo}`),
    '步骤尝试内 callNo',
  )

  const nodesById = new Map(plan.nodes.map((node) => [node.nodeId, node]))
  for (const call of calls) {
    if (!toolsByName.has(call.toolName)) {
      fail('调用轨迹包含当前工作流未注册工具')
    }
    const node = nodesById.get(call.planNodeId)
    if (
      !node ||
      node.stepId !== call.stepId ||
      node.stepNo !== call.stepNo ||
      node.stepType !== call.stepType ||
      node.toolName !== call.toolName ||
      node.toolVersion !== call.toolVersion ||
      node.inputSchema !== call.inputSchema ||
      node.outputSchema !== call.outputSchema ||
      node.schemaVersion !== call.schemaVersion ||
      node.modelCallCost !== call.modelCallCost
    ) {
      fail('工具调用没有准确绑定当前计划节点')
    }
    if (call.attemptNo > node.maxAttempts || call.callNo > node.maxAttempts) {
      fail('工具调用尝试次数超过计划上限')
    }
    if (Date.parse(call.deadlineAt) > Date.parse(budget.deadlineAt)) {
      fail('工具调用截止时间超过 Run 预算')
    }
    if (call.finishedAt !== null && Date.parse(call.finishedAt) < Date.parse(call.startedAt)) {
      fail('工具调用完成时间早于开始时间')
    }
  }
}

function assertContract(value: JsonObject, contract: AgentToolTraceContract, label: string) {
  const fields = [
    ['stepType', contract.stepType],
    ['artifactType', contract.artifactType],
    ['toolName', contract.toolName],
    ['toolVersion', contract.toolVersion],
    ['inputSchema', contract.inputSchema],
    ['outputSchema', contract.outputSchema],
    ['schemaVersion', contract.schemaVersion],
  ] as const
  for (const [field, expected] of fields) {
    if (field === 'artifactType' && !(field in value)) continue
    if (readNonBlankString(value, field) !== expected) {
      fail(`${label} 的 ${field} 不符合受信任契约`)
    }
  }
}

function readExactObject<K extends string>(
  value: unknown,
  label: string,
  expectedKeys: readonly K[],
): JsonObject & Record<K, unknown> {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    fail(`${label} 必须是对象`)
  }
  const object = value as JsonObject
  const actualKeys = Object.keys(object)
  const expected = new Set<string>(expectedKeys)
  if (
    actualKeys.length !== expectedKeys.length ||
    actualKeys.some((key) => !expected.has(key)) ||
    expectedKeys.some((key) => !(key in object))
  ) {
    fail(`${label} 字段集合不符合冻结契约`)
  }
  return object as JsonObject & Record<K, unknown>
}

function readArray(value: JsonObject, key: string): unknown[] {
  const found = value[key]
  if (!Array.isArray(found)) fail(`${key} 必须是数组`)
  return found
}

function readNonBlankString(value: JsonObject, key: string): string {
  const found = value[key]
  if (typeof found !== 'string' || found.trim().length === 0) {
    fail(`${key} 必须是非空字符串`)
  }
  return found
}

function readUniqueNonBlankStringArray(value: JsonObject, key: string): string[] {
  const found = readArray(value, key)
  if (found.some((item) => typeof item !== 'string' || item.trim().length === 0)) {
    fail(`${key} 必须只包含非空字符串`)
  }
  const strings = found as string[]
  ensureUnique(strings, key)
  return strings
}

function readBoolean(value: JsonObject, key: string): boolean {
  const found = value[key]
  if (typeof found !== 'boolean') fail(`${key} 必须是布尔值`)
  return found
}

function readPositiveInteger(value: JsonObject, key: string): number {
  return readIntegerInRange(value, key, 1, Number.MAX_SAFE_INTEGER)
}

function readNullablePositiveInteger(value: JsonObject, key: string): number | null {
  if (value[key] === null) return null
  return readPositiveInteger(value, key)
}

function readIntegerInRange(value: JsonObject, key: string, min: number, max: number): number {
  const found = value[key]
  if (typeof found !== 'number' || !Number.isSafeInteger(found) || found < min || found > max) {
    fail(`${key} 必须是 ${min} 到 ${max} 的整数`)
  }
  return found
}

function readNullableIntegerInRange(
  value: JsonObject,
  key: string,
  min: number,
  max: number,
): number | null {
  if (value[key] === null) return null
  return readIntegerInRange(value, key, min, max)
}

function readUniquePositiveIntegerArray(value: JsonObject, key: string): number[] {
  const found = readArray(value, key)
  if (
    found.length > 20 ||
    found.some((item) => typeof item !== 'number' || !Number.isSafeInteger(item) || item < 1)
  ) {
    fail(`${key} 必须只包含正整数`)
  }
  const numbers = found as number[]
  ensureUnique(numbers, key)
  return numbers
}

function readPattern(value: JsonObject, key: string, pattern: RegExp): string {
  const found = readNonBlankString(value, key)
  if (!pattern.test(found)) fail(`${key} 格式不正确`)
  return found
}

function readNullablePattern(value: JsonObject, key: string, pattern: RegExp): string | null {
  if (value[key] === null) return null
  return readPattern(value, key, pattern)
}

function readNullableNonBlankString(value: JsonObject, key: string): string | null {
  if (value[key] === null) return null
  return readNonBlankString(value, key)
}

function readDateTime(value: JsonObject, key: string): string {
  const found = readNonBlankString(value, key)
  if (!ISO_DATE_TIME_PATTERN.test(found) || Number.isNaN(Date.parse(found))) {
    fail(`${key} 必须是 ISO 日期时间`)
  }
  return found
}

function readNullableDateTime(value: JsonObject, key: string): string | null {
  if (value[key] === null) return null
  return readDateTime(value, key)
}

function readEnum<T extends string>(
  value: JsonObject,
  key: string,
  allowed: Set<T>,
  label: string,
): T {
  const found = readNonBlankString(value, key)
  if (!allowed.has(found as T)) fail(`${label}不受支持`)
  return found as T
}

function ensureUnique<T>(values: T[], label: string) {
  if (new Set(values).size !== values.length) fail(`${label} 不能重复`)
}

function fail(message: string): never {
  throw new AgentExecutionTraceContractError(message)
}
