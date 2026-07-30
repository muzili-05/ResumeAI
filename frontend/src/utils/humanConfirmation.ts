import type {
  AgentRunStatus,
  HumanConfirmation,
  HumanConfirmationAnswerResult,
  HumanConfirmationDecision,
  HumanConfirmationList,
} from '../api/types'

const RUN_STATUSES = new Set<AgentRunStatus>([
  'CREATED',
  'RUNNING',
  'WAITING_HUMAN',
  'SUCCEEDED',
  'FAILED',
  'CANCELLED',
])
const CONFIRMATION_STATUSES = new Set(['PENDING', 'ANSWERED', 'CANCELLED'])
const CLAIM_TYPES = new Set(['SUMMARY', 'HIGHLIGHT'])
const DECISIONS = new Set<HumanConfirmationDecision>(['CONFIRM', 'REMOVE'])
const CLAIM_ID_PATTERN = /^claim_[0-9a-f]{64}$/
const SHA256_PATTERN = /^[0-9a-f]{64}$/

export class HumanConfirmationContractError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'HumanConfirmationContractError'
  }
}

export function parseHumanConfirmationList(
  value: unknown,
  expectedRunId: number,
): HumanConfirmationList {
  const result = readRecord(value, '确认列表')
  const runId = readPositiveInteger(result.runId, 'runId')
  if (runId !== expectedRunId) fail('确认列表与当前 Run 不匹配')
  const runStatus = readRunStatus(result.runStatus)
  if (!Array.isArray(result.confirmations)) fail('confirmations 不是数组')

  const ids = new Set<number>()
  const claimIds = new Set<string>()
  const confirmations = result.confirmations.map((item, index) => {
    const confirmation = parseConfirmation(item, `confirmations[${index}]`)
    if (confirmation.runId !== expectedRunId) fail('确认项与当前 Run 不匹配')
    if (ids.has(confirmation.id)) fail('确认项编号重复')
    if (claimIds.has(confirmation.claimId)) fail('Claim 编号重复')
    ids.add(confirmation.id)
    claimIds.add(confirmation.claimId)
    return confirmation
  })

  return { runId, runStatus, confirmations }
}

export function parseHumanConfirmationAnswer(
  value: unknown,
  expectedRunId: number,
  expectedConfirmationId: number,
  submittedVersion: number,
  submittedDecision: HumanConfirmationDecision,
): HumanConfirmationAnswerResult {
  const result = readRecord(value, '确认回答')
  const confirmation = parseConfirmation(result.confirmation, 'confirmation')
  if (
    confirmation.runId !== expectedRunId ||
    confirmation.id !== expectedConfirmationId ||
    confirmation.status !== 'ANSWERED' ||
    confirmation.version !== submittedVersion + 1 ||
    confirmation.decision !== submittedDecision
  ) {
    fail('回答结果与本次提交不匹配')
  }
  const runStatus = readRunStatus(result.runStatus)
  if (typeof result.runResumed !== 'boolean') fail('runResumed 不是布尔值')
  if (result.runResumed && runStatus !== 'RUNNING') fail('恢复标记与 Run 状态冲突')
  return { confirmation, runStatus, runResumed: result.runResumed }
}

function parseConfirmation(value: unknown, path: string): HumanConfirmation {
  const item = readRecord(value, path)
  const status = readEnum(item.status, CONFIRMATION_STATUSES, `${path}.status`)
  const decision =
    item.decision === null ? null : readEnum(item.decision, DECISIONS, `${path}.decision`)
  const answeredTime = readNullableNonBlankString(item.answeredTime, `${path}.answeredTime`)
  if (status === 'PENDING' && (decision !== null || answeredTime !== null)) {
    fail(`${path} 的待确认状态包含答案`)
  }
  if (status === 'ANSWERED' && (decision === null || answeredTime === null)) {
    fail(`${path} 的已回答状态缺少答案`)
  }
  if (!Array.isArray(item.options)) fail(`${path}.options 不是数组`)
  const options = item.options.map((option, index) =>
    readEnum(option, DECISIONS, `${path}.options[${index}]`),
  )
  if (options.length !== 2 || options[0] !== 'CONFIRM' || options[1] !== 'REMOVE') {
    fail(`${path}.options 不符合服务端固定协议`)
  }

  return {
    id: readPositiveInteger(item.id, `${path}.id`),
    runId: readPositiveInteger(item.runId, `${path}.runId`),
    stepId: readPositiveInteger(item.stepId, `${path}.stepId`),
    assessmentArtifactId: readPositiveInteger(
      item.assessmentArtifactId,
      `${path}.assessmentArtifactId`,
    ),
    claimId: readPattern(item.claimId, CLAIM_ID_PATTERN, `${path}.claimId`),
    claimType: readEnum(item.claimType, CLAIM_TYPES, `${path}.claimType`),
    claimIndex: readNonNegativeInteger(item.claimIndex, `${path}.claimIndex`),
    claimText: readNonBlankString(item.claimText, `${path}.claimText`),
    claimTextSha256: readPattern(item.claimTextSha256, SHA256_PATTERN, `${path}.claimTextSha256`),
    reasonCode: readNonBlankString(item.reasonCode, `${path}.reasonCode`),
    question: readNonBlankString(item.question, `${path}.question`),
    options,
    status,
    version: readPositiveInteger(item.version, `${path}.version`),
    decision,
    answeredTime,
    createTime: readNonBlankString(item.createTime, `${path}.createTime`),
    updateTime: readNonBlankString(item.updateTime, `${path}.updateTime`),
  }
}

function readRecord(value: unknown, path: string): Record<string, unknown> {
  if (typeof value !== 'object' || value === null || Array.isArray(value)) {
    fail(`${path} 不是对象`)
  }
  return value as Record<string, unknown>
}

function readRunStatus(value: unknown): AgentRunStatus {
  return readEnum(value, RUN_STATUSES, 'runStatus')
}

function readPositiveInteger(value: unknown, path: string): number {
  if (!Number.isSafeInteger(value) || Number(value) <= 0) fail(`${path} 不是正整数`)
  return value as number
}

function readNonNegativeInteger(value: unknown, path: string): number {
  if (!Number.isSafeInteger(value) || Number(value) < 0) fail(`${path} 不是非负整数`)
  return value as number
}

function readNonBlankString(value: unknown, path: string): string {
  if (typeof value !== 'string' || !value.trim()) fail(`${path} 不是非空字符串`)
  return value
}

function readNullableNonBlankString(value: unknown, path: string): string | null {
  return value === null ? null : readNonBlankString(value, path)
}

function readPattern(value: unknown, pattern: RegExp, path: string): string {
  const text = readNonBlankString(value, path)
  if (!pattern.test(text)) fail(`${path} 格式错误`)
  return text
}

function readEnum<T extends string>(value: unknown, allowed: Set<T>, path: string): T {
  if (typeof value !== 'string' || !allowed.has(value as T)) fail(`${path} 枚举值非法`)
  return value as T
}

function fail(message: string): never {
  throw new HumanConfirmationContractError(message)
}
