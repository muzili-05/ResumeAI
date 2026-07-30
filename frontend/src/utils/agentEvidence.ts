import type {
  AgentStepDetail,
  EvidenceSet,
  GapFinding,
  GapReport,
  JdProfile,
  JdRequirement,
  ResumeEvidence,
  ToolArtifactEnvelope,
} from '../api/types'

type JsonObject = Record<string, unknown>

interface ArtifactContract {
  stepType: string
  artifactType: string
  artifactVersion: number
  toolName: string
  toolVersion: string
  schemaVersion: string
  inputSchema: string
  outputSchema: string
}

export const A2_ARTIFACT_CONTRACTS = {
  jdProfile: {
    stepType: 'ANALYZE_JD',
    artifactType: 'JD_PROFILE',
    artifactVersion: 1,
    toolName: 'jd-analyzer',
    toolVersion: '1.0.0',
    schemaVersion: '1.0.0',
    inputSchema: 'career-agent.jd-analysis-input',
    outputSchema: 'career-agent.jd-profile',
  },
  evidenceSet: {
    stepType: 'EXTRACT_EVIDENCE',
    artifactType: 'RESUME_EVIDENCE_SNAPSHOT',
    artifactVersion: 1,
    toolName: 'resume-evidence-extractor',
    toolVersion: '1.0.0',
    schemaVersion: '1.0.0',
    inputSchema: 'career-agent.resume-evidence-input',
    outputSchema: 'career-agent.resume-evidence-set',
  },
  gapReport: {
    stepType: 'ANALYZE_GAP',
    artifactType: 'GAP_ANALYSIS',
    artifactVersion: 1,
    toolName: 'gap-analyzer',
    toolVersion: '1.0.0',
    schemaVersion: '1.0.0',
    inputSchema: 'career-agent.gap-analysis-input',
    outputSchema: 'career-agent.gap-report',
  },
} as const satisfies Record<string, ArtifactContract>

export interface EvidenceTraceTool {
  stepType: string
  toolName: string
  toolVersion: string
  schemaVersion: string
}

export interface EvidenceTraceItem {
  requirement: JdRequirement
  finding: GapFinding
  evidence: ResumeEvidence[]
}

export interface AgentEvidenceTrace {
  runId: number
  resumeId: number
  resumeContentVersion: string
  jdContentVersion: string
  score: number
  totalRequirements: number
  matchedCount: number
  partialCount: number
  unknownCount: number
  tools: EvidenceTraceTool[]
  items: EvidenceTraceItem[]
}

export interface TraceArtifactInput {
  step: AgentStepDetail
  artifact: unknown
}

export interface TraceArtifactBundle {
  jdProfile: TraceArtifactInput
  evidenceSet: TraceArtifactInput
  gapReport: TraceArtifactInput
}

export class AgentEvidenceContractError extends Error {
  constructor(message: string) {
    super(message)
    this.name = 'AgentEvidenceContractError'
  }
}

interface ValidatedArtifact<T> {
  id: number
  contentHash: string
  envelope: ToolArtifactEnvelope<T>
}

const SHA_256_PATTERN = /^[a-f0-9]{64}$/
const JD_CONTENT_VERSION_PATTERN = /^jdv_[a-f0-9]{64}$/
const RESUME_CONTENT_VERSION_PATTERN = /^rv_[a-f0-9]{64}$/
const REQUIREMENT_ID_PATTERN = /^jdr_[a-f0-9]{64}$/
const EVIDENCE_ID_PATTERN = /^ev_[a-f0-9]{64}$/

export function parseAgentEvidenceTrace(
  runId: number,
  resumeId: number,
  bundle: TraceArtifactBundle,
): AgentEvidenceTrace {
  const jdArtifact = validateArtifact(
    bundle.jdProfile,
    runId,
    A2_ARTIFACT_CONTRACTS.jdProfile,
    parseJdProfile,
  )
  const evidenceArtifact = validateArtifact(
    bundle.evidenceSet,
    runId,
    A2_ARTIFACT_CONTRACTS.evidenceSet,
    parseEvidenceSet,
  )
  const gapArtifact = validateArtifact(
    bundle.gapReport,
    runId,
    A2_ARTIFACT_CONTRACTS.gapReport,
    parseGapReport,
  )

  validateVersions(jdArtifact.envelope, evidenceArtifact.envelope, gapArtifact.envelope)
  if (evidenceArtifact.envelope.data.resumeId !== resumeId) {
    fail('证据产物的简历编号与当前运行不一致')
  }
  if (gapArtifact.envelope.data.jdProfileArtifactId !== jdArtifact.id) {
    fail('差距产物引用了错误的 JD 产物')
  }
  if (gapArtifact.envelope.data.evidenceArtifactId !== evidenceArtifact.id) {
    fail('差距产物引用了错误的证据产物')
  }
  if (!sameNumberSet(gapArtifact.envelope.inputArtifactIds, [jdArtifact.id, evidenceArtifact.id])) {
    fail('差距工具输入产物集合不完整')
  }

  const requirements = jdArtifact.envelope.data.requirements
  const evidence = evidenceArtifact.envelope.data.evidence
  const report = gapArtifact.envelope.data
  validateTraceReferences(requirements, evidence, report)

  const findingsByRequirement = new Map(
    report.findings.map((finding) => [finding.requirementId, finding]),
  )
  const evidenceById = new Map(evidence.map((item) => [item.evidenceId, item]))
  const items = [...requirements]
    .sort((left, right) => left.order - right.order)
    .map((requirement) => {
      const finding = findingsByRequirement.get(requirement.requirementId)
      if (!finding) fail('岗位条目缺少差距结论')
      return {
        requirement,
        finding,
        evidence: finding.evidenceIds.map((id) => {
          const matched = evidenceById.get(id)
          if (!matched) fail('差距结论引用了不存在的简历证据')
          return matched
        }),
      }
    })

  return {
    runId,
    resumeId,
    resumeContentVersion: evidenceArtifact.envelope.resumeContentVersion!,
    jdContentVersion: jdArtifact.envelope.jdContentVersion!,
    score: report.score,
    totalRequirements: report.totalRequirements,
    matchedCount: report.matchedCount,
    partialCount: report.partialCount,
    unknownCount: report.unknownCount,
    tools: [
      toTraceTool(A2_ARTIFACT_CONTRACTS.jdProfile),
      toTraceTool(A2_ARTIFACT_CONTRACTS.evidenceSet),
      toTraceTool(A2_ARTIFACT_CONTRACTS.gapReport),
    ],
    items,
  }
}

function validateArtifact<T>(
  input: TraceArtifactInput,
  expectedRunId: number,
  contract: ArtifactContract,
  parseData: (value: unknown) => T,
): ValidatedArtifact<T> {
  if (input.step.stepType !== contract.stepType || input.step.status !== 'SUCCEEDED') {
    fail(`步骤 ${contract.stepType} 尚未生成可信产物`)
  }
  const artifact = readObject(input.artifact, `${contract.artifactType} 产物`)
  const id = readPositiveInteger(artifact, 'id')
  if (id !== input.step.outputArtifactId) {
    fail(`${contract.artifactType} 产物编号与步骤输出不一致`)
  }
  if (readPositiveInteger(artifact, 'runId') !== expectedRunId) {
    fail(`${contract.artifactType} 产物不属于当前运行`)
  }
  if (readPositiveInteger(artifact, 'producerStepId') !== input.step.id) {
    fail(`${contract.artifactType} 产物与生产步骤不一致`)
  }
  if (readNonBlankString(artifact, 'artifactType') !== contract.artifactType) {
    fail(`${contract.artifactType} 产物类型不一致`)
  }
  if (readPositiveInteger(artifact, 'artifactVersion') !== contract.artifactVersion) {
    fail(`${contract.artifactType} 产物版本不受支持`)
  }
  const contentHash = readSha256(artifact, 'contentHash')
  readDateTime(artifact, 'createdAt')

  const envelope = parseEnvelope(artifact.content, contract, parseData)
  return { id, contentHash, envelope }
}

function parseEnvelope<T>(
  value: unknown,
  contract: ArtifactContract,
  parseData: (value: unknown) => T,
): ToolArtifactEnvelope<T> {
  const envelope = readObject(value, `${contract.artifactType} 内容`)
  if (readNonBlankString(envelope, 'toolName') !== contract.toolName) {
    fail(`${contract.artifactType} 工具名称不受信任`)
  }
  if (readNonBlankString(envelope, 'toolVersion') !== contract.toolVersion) {
    fail(`${contract.artifactType} 工具版本不受支持`)
  }
  if (readNonBlankString(envelope, 'schemaVersion') !== contract.schemaVersion) {
    fail(`${contract.artifactType} Schema 版本不受支持`)
  }
  if (readNonBlankString(envelope, 'inputSchema') !== contract.inputSchema) {
    fail(`${contract.artifactType} 输入 Schema 不受支持`)
  }
  if (readNonBlankString(envelope, 'outputSchema') !== contract.outputSchema) {
    fail(`${contract.artifactType} 输出 Schema 不受支持`)
  }

  return {
    toolName: contract.toolName,
    toolVersion: contract.toolVersion,
    schemaVersion: contract.schemaVersion,
    inputSchema: contract.inputSchema,
    outputSchema: contract.outputSchema,
    inputArtifactIds: readUniquePositiveIntegerArray(envelope, 'inputArtifactIds'),
    inputHash: readSha256(envelope, 'inputHash'),
    resumeContentVersion: readNullablePattern(
      envelope,
      'resumeContentVersion',
      RESUME_CONTENT_VERSION_PATTERN,
    ),
    jdContentVersion: readNullablePattern(envelope, 'jdContentVersion', JD_CONTENT_VERSION_PATTERN),
    data: parseData(envelope.data),
  }
}

function parseJdProfile(value: unknown): JdProfile {
  const profile = readObject(value, 'JD Profile')
  const requirements = readArray(profile, 'requirements').map((item, index) =>
    parseRequirement(item, index),
  )
  if (requirements.length === 0 || requirements.length > 100) {
    fail('JD requirements 数量必须在 1 到 100 之间')
  }
  ensureUnique(
    requirements.map((item) => item.requirementId),
    'JD requirementId',
  )
  ensureUnique(
    requirements.map((item) => item.order),
    'JD order',
  )
  return {
    jdContentVersion: readPattern(profile, 'jdContentVersion', JD_CONTENT_VERSION_PATTERN),
    sourceSha256: readSha256(profile, 'sourceSha256'),
    requirements,
  }
}

function parseRequirement(value: unknown, index: number): JdRequirement {
  const requirement = readObject(value, `JD 条目 ${index + 1}`)
  const sourceStart = readNonNegativeInteger(requirement, 'sourceStart')
  const sourceEnd = readPositiveInteger(requirement, 'sourceEnd')
  const lineStart = readPositiveInteger(requirement, 'lineStart')
  const lineEnd = readPositiveInteger(requirement, 'lineEnd')
  validateRange(sourceStart, sourceEnd, lineStart, lineEnd, 'JD 条目')
  const category = readNonBlankString(requirement, 'category')
  if (
    category !== 'TECHNICAL' &&
    category !== 'EXPERIENCE' &&
    category !== 'EDUCATION' &&
    category !== 'RESPONSIBILITY' &&
    category !== 'OTHER'
  ) {
    fail('JD category 不受支持')
  }
  const priority = readNonBlankString(requirement, 'priority')
  if (priority !== 'REQUIRED' && priority !== 'PREFERRED' && priority !== 'NORMAL') {
    fail('JD priority 不受支持')
  }
  return {
    requirementId: readPattern(requirement, 'requirementId', REQUIREMENT_ID_PATTERN),
    order: readPositiveInteger(requirement, 'order'),
    category,
    text: readNonBlankString(requirement, 'text'),
    priority,
    sourceStart,
    sourceEnd,
    lineStart,
    lineEnd,
    normalizedTerms: readStringArray(requirement, 'normalizedTerms'),
  }
}

function parseEvidenceSet(value: unknown): EvidenceSet {
  const evidenceSet = readObject(value, 'Evidence Set')
  const evidence = readArray(evidenceSet, 'evidence').map((item, index) =>
    parseEvidence(item, index),
  )
  if (evidence.length === 0 || evidence.length > 200) {
    fail('Evidence Set 数量必须在 1 到 200 之间')
  }
  ensureUnique(
    evidence.map((item) => item.evidenceId),
    'evidenceId',
  )
  return {
    resumeId: readPositiveInteger(evidenceSet, 'resumeId'),
    resumeContentVersion: readPattern(
      evidenceSet,
      'resumeContentVersion',
      RESUME_CONTENT_VERSION_PATTERN,
    ),
    sourceSha256: readSha256(evidenceSet, 'sourceSha256'),
    evidence,
  }
}

function parseEvidence(value: unknown, index: number): ResumeEvidence {
  const evidence = readObject(value, `简历证据 ${index + 1}`)
  const sourceStart = readNonNegativeInteger(evidence, 'sourceStart')
  const sourceEnd = readPositiveInteger(evidence, 'sourceEnd')
  const lineStart = readPositiveInteger(evidence, 'lineStart')
  const lineEnd = readPositiveInteger(evidence, 'lineEnd')
  validateRange(sourceStart, sourceEnd, lineStart, lineEnd, '简历证据')
  const sourcePageValue = evidence.sourcePage
  if (
    sourcePageValue !== null &&
    (typeof sourcePageValue !== 'number' ||
      !Number.isSafeInteger(sourcePageValue) ||
      sourcePageValue < 1)
  ) {
    fail('简历证据 sourcePage 必须是正整数或 null')
  }
  const evidenceType = readNonBlankString(evidence, 'evidenceType')
  if (
    evidenceType !== 'SKILL' &&
    evidenceType !== 'EXPERIENCE' &&
    evidenceType !== 'PROJECT' &&
    evidenceType !== 'EDUCATION' &&
    evidenceType !== 'ACHIEVEMENT' &&
    evidenceType !== 'STATEMENT'
  ) {
    fail('简历证据 evidenceType 不受支持')
  }
  return {
    evidenceId: readPattern(evidence, 'evidenceId', EVIDENCE_ID_PATTERN),
    evidenceType,
    sectionName: readNonBlankString(evidence, 'sectionName'),
    sourceText: readNonBlankString(evidence, 'sourceText'),
    sourceTextSha256: readSha256(evidence, 'sourceTextSha256'),
    sourceStart,
    sourceEnd,
    lineStart,
    lineEnd,
    sourcePage: sourcePageValue as number | null,
    normalizedTerms: readStringArray(evidence, 'normalizedTerms'),
    numbers: readStringArray(evidence, 'numbers'),
  }
}

function parseGapReport(value: unknown): GapReport {
  const report = readObject(value, 'Gap Report')
  const findings = readArray(report, 'findings').map((item, index) => parseFinding(item, index))
  if (findings.length === 0 || findings.length > 100) {
    fail('Gap findings 数量必须在 1 到 100 之间')
  }
  return {
    jdProfileArtifactId: readPositiveInteger(report, 'jdProfileArtifactId'),
    evidenceArtifactId: readPositiveInteger(report, 'evidenceArtifactId'),
    jdContentVersion: readPattern(report, 'jdContentVersion', JD_CONTENT_VERSION_PATTERN),
    resumeContentVersion: readPattern(
      report,
      'resumeContentVersion',
      RESUME_CONTENT_VERSION_PATTERN,
    ),
    score: readIntegerInRange(report, 'score', 0, 100),
    totalRequirements: readPositiveInteger(report, 'totalRequirements'),
    matchedCount: readNonNegativeInteger(report, 'matchedCount'),
    partialCount: readNonNegativeInteger(report, 'partialCount'),
    unknownCount: readNonNegativeInteger(report, 'unknownCount'),
    findings,
  }
}

function parseFinding(value: unknown, index: number): GapFinding {
  const finding = readObject(value, `差距结论 ${index + 1}`)
  const status = readNonBlankString(finding, 'status')
  if (status !== 'MATCHED' && status !== 'PARTIAL' && status !== 'UNKNOWN') {
    fail('差距结论状态不受支持')
  }
  const action = readNonBlankString(finding, 'action')
  if (action !== 'NONE' && action !== 'NEED_CONFIRMATION') {
    fail('差距结论动作不受支持')
  }
  return {
    requirementId: readPattern(finding, 'requirementId', REQUIREMENT_ID_PATTERN),
    requirementText: readNonBlankString(finding, 'requirementText'),
    status,
    action,
    evidenceIds: readUniquePatternArray(finding, 'evidenceIds', EVIDENCE_ID_PATTERN),
    matchedTerms: readStringArray(finding, 'matchedTerms'),
    missingTerms: readStringArray(finding, 'missingTerms'),
    reason: readNonBlankString(finding, 'reason'),
    confirmationQuestion: readNullableNonBlankString(finding, 'confirmationQuestion'),
  }
}

function validateVersions(
  jd: ToolArtifactEnvelope<JdProfile>,
  evidence: ToolArtifactEnvelope<EvidenceSet>,
  gap: ToolArtifactEnvelope<GapReport>,
) {
  if (jd.resumeContentVersion !== null || jd.jdContentVersion !== jd.data.jdContentVersion) {
    fail('JD 产物内容版本不一致')
  }
  if (
    evidence.jdContentVersion !== null ||
    evidence.resumeContentVersion !== evidence.data.resumeContentVersion
  ) {
    fail('简历证据产物内容版本不一致')
  }
  if (
    gap.resumeContentVersion !== evidence.resumeContentVersion ||
    gap.jdContentVersion !== jd.jdContentVersion ||
    gap.resumeContentVersion !== gap.data.resumeContentVersion ||
    gap.jdContentVersion !== gap.data.jdContentVersion
  ) {
    fail('差距产物使用了不同版本的 JD 或简历')
  }
}

function validateTraceReferences(
  requirements: JdRequirement[],
  evidence: ResumeEvidence[],
  report: GapReport,
) {
  if (
    report.totalRequirements !== requirements.length ||
    report.findings.length !== requirements.length
  ) {
    fail('差距结论数量与 JD 条目数量不一致')
  }
  ensureUnique(
    report.findings.map((item) => item.requirementId),
    'Gap requirementId',
  )

  const requirementsById = new Map(requirements.map((item) => [item.requirementId, item]))
  const evidenceIds = new Set(evidence.map((item) => item.evidenceId))
  let matchedCount = 0
  let partialCount = 0
  let unknownCount = 0

  for (const finding of report.findings) {
    const requirement = requirementsById.get(finding.requirementId)
    if (!requirement || requirement.text !== finding.requirementText) {
      fail('差距结论引用了未知或不一致的 JD 条目')
    }
    if (finding.evidenceIds.some((id) => !evidenceIds.has(id))) {
      fail('差距结论引用了不存在的简历证据')
    }
    if (finding.status === 'MATCHED') {
      matchedCount += 1
      if (
        finding.evidenceIds.length === 0 ||
        finding.action !== 'NONE' ||
        finding.confirmationQuestion !== null
      ) {
        fail('MATCHED 结论必须有证据且不能请求人工补造')
      }
    } else if (finding.status === 'PARTIAL') {
      partialCount += 1
      if (
        finding.evidenceIds.length === 0 ||
        finding.action !== 'NEED_CONFIRMATION' ||
        finding.confirmationQuestion === null
      ) {
        fail('PARTIAL 结论必须至少引用一条证据')
      }
    } else {
      unknownCount += 1
      if (
        finding.evidenceIds.length !== 0 ||
        finding.matchedTerms.length !== 0 ||
        finding.action !== 'NEED_CONFIRMATION' ||
        finding.confirmationQuestion === null
      ) {
        fail('UNKNOWN 结论必须无证据并标记 NEED_CONFIRMATION')
      }
    }
  }

  if (
    report.matchedCount !== matchedCount ||
    report.partialCount !== partialCount ||
    report.unknownCount !== unknownCount
  ) {
    fail('差距结论统计与明细不一致')
  }
}

function toTraceTool(contract: ArtifactContract): EvidenceTraceTool {
  return {
    stepType: contract.stepType,
    toolName: contract.toolName,
    toolVersion: contract.toolVersion,
    schemaVersion: contract.schemaVersion,
  }
}

function readObject(value: unknown, label: string): JsonObject {
  if (value === null || typeof value !== 'object' || Array.isArray(value)) {
    fail(`${label} 必须是对象`)
  }
  return value as JsonObject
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

function readStringArray(value: JsonObject, key: string): string[] {
  const found = readArray(value, key)
  if (found.some((item) => typeof item !== 'string' || item.trim().length === 0)) {
    fail(`${key} 必须只包含非空字符串`)
  }
  return found as string[]
}

function readUniqueStringArray(value: JsonObject, key: string): string[] {
  const found = readStringArray(value, key)
  ensureUnique(found, key)
  return found
}

function readUniquePatternArray(value: JsonObject, key: string, pattern: RegExp): string[] {
  const found = readUniqueStringArray(value, key)
  if (found.some((item) => !pattern.test(item))) fail(`${key} 包含格式不正确的标识`)
  return found
}

function readPositiveInteger(value: JsonObject, key: string): number {
  return readIntegerInRange(value, key, 1, Number.MAX_SAFE_INTEGER)
}

function readNonNegativeInteger(value: JsonObject, key: string): number {
  return readIntegerInRange(value, key, 0, Number.MAX_SAFE_INTEGER)
}

function readIntegerInRange(value: JsonObject, key: string, min: number, max: number): number {
  const found = value[key]
  if (typeof found !== 'number' || !Number.isSafeInteger(found) || found < min || found > max) {
    fail(`${key} 必须是 ${min} 到 ${max} 的整数`)
  }
  return found
}

function readUniquePositiveIntegerArray(value: JsonObject, key: string): number[] {
  const found = readArray(value, key)
  if (found.some((item) => typeof item !== 'number' || !Number.isSafeInteger(item) || item < 1)) {
    fail(`${key} 必须只包含正整数`)
  }
  const numbers = found as number[]
  ensureUnique(numbers, key)
  return numbers
}

function readSha256(value: JsonObject, key: string): string {
  return readPattern(value, key, SHA_256_PATTERN)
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
  if (Number.isNaN(Date.parse(found))) fail(`${key} 必须是有效时间`)
  return found
}

function validateRange(
  sourceStart: number,
  sourceEnd: number,
  lineStart: number,
  lineEnd: number,
  label: string,
) {
  if (sourceEnd <= sourceStart || lineEnd < lineStart) {
    fail(`${label} 的原文位置范围无效`)
  }
}

function ensureUnique<T>(values: T[], label: string) {
  if (new Set(values).size !== values.length) fail(`${label} 不能重复`)
}

function sameNumberSet(left: number[], right: number[]) {
  return left.length === right.length && left.every((item) => right.includes(item))
}

function fail(message: string): never {
  throw new AgentEvidenceContractError(message)
}
