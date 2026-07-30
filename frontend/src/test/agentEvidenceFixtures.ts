import type {
  AgentArtifact,
  AgentStepDetail,
  EvidenceSet,
  GapReport,
  JdProfile,
  ToolArtifactEnvelope,
} from '../api/types'
import {
  A2_ARTIFACT_CONTRACTS,
  parseAgentEvidenceTrace,
  type AgentEvidenceTrace,
} from '../utils/agentEvidence'

export const JD_CONTENT_VERSION = `jdv_${'a'.repeat(64)}`
export const RESUME_CONTENT_VERSION = `rv_${'b'.repeat(64)}`
export const REDIS_REQUIREMENT_ID = `jdr_${'1'.repeat(64)}`
export const KUBERNETES_REQUIREMENT_ID = `jdr_${'2'.repeat(64)}`
export const REDIS_EVIDENCE_ID = `ev_${'3'.repeat(64)}`
const JD_SOURCE_HASH = 'a'.repeat(64)
const RESUME_SOURCE_HASH = 'b'.repeat(64)
const ARTIFACT_CONTENT_HASH = 'c'.repeat(64)
const INPUT_HASH = 'd'.repeat(64)

const STEP_TYPES = [
  'VALIDATE_GOAL',
  'ANALYZE_JD',
  'EXTRACT_EVIDENCE',
  'ANALYZE_GAP',
  'REWRITE_RESUME',
  'FACT_CHECK',
  'GENERATE_REPORT',
] as const

export function buildA2Steps(checkpointStepNo = 7): AgentStepDetail[] {
  return STEP_TYPES.map((stepType, index) => {
    const stepNo = index + 1
    const succeeded = stepNo <= checkpointStepNo
    return {
      id: 1_000 + stepNo,
      stepNo,
      stepType,
      status: succeeded ? 'SUCCEEDED' : 'PENDING',
      inputSummary: `步骤 ${stepNo} 输入`,
      outputSummary: succeeded ? `步骤 ${stepNo} 输出` : null,
      outputArtifactId: succeeded ? 2_000 + stepNo : null,
      attemptCount: succeeded ? 1 : 0,
      latencyMs: succeeded ? stepNo * 10 : null,
      errorCode: null,
      errorMessage: null,
      startedAt: succeeded ? '2026-07-28T12:00:00' : null,
      finishedAt: succeeded ? '2026-07-28T12:00:01' : null,
    }
  })
}

export function buildValidA2Artifacts(runId = 201, resumeId = 7) {
  const jdProfile: JdProfile = {
    jdContentVersion: JD_CONTENT_VERSION,
    sourceSha256: JD_SOURCE_HASH,
    requirements: [
      {
        requirementId: REDIS_REQUIREMENT_ID,
        order: 1,
        category: 'TECHNICAL',
        text: '熟悉 Redis，并能用于高并发缓存场景',
        priority: 'REQUIRED',
        sourceStart: 0,
        sourceEnd: 21,
        lineStart: 1,
        lineEnd: 1,
        normalizedTerms: ['redis', '高并发', '缓存'],
      },
      {
        requirementId: KUBERNETES_REQUIREMENT_ID,
        order: 2,
        category: 'TECHNICAL',
        text: '具备 Kubernetes 生产实践',
        priority: 'PREFERRED',
        sourceStart: 22,
        sourceEnd: 40,
        lineStart: 2,
        lineEnd: 2,
        normalizedTerms: ['kubernetes'],
      },
    ],
  }
  const evidenceSet: EvidenceSet = {
    resumeId,
    resumeContentVersion: RESUME_CONTENT_VERSION,
    sourceSha256: RESUME_SOURCE_HASH,
    evidence: [
      {
        evidenceId: REDIS_EVIDENCE_ID,
        evidenceType: 'PROJECT',
        sectionName: '项目经历',
        sourceText: '使用 Redis 缓存热点岗位数据，并处理缓存穿透问题。',
        sourceTextSha256: 'e'.repeat(64),
        sourceStart: 120,
        sourceEnd: 148,
        lineStart: 12,
        lineEnd: 13,
        sourcePage: 1,
        normalizedTerms: ['redis', '缓存', '缓存穿透'],
        numbers: [],
      },
    ],
  }
  const gapReport: GapReport = {
    jdProfileArtifactId: 2_002,
    evidenceArtifactId: 2_003,
    jdContentVersion: JD_CONTENT_VERSION,
    resumeContentVersion: RESUME_CONTENT_VERSION,
    score: 62,
    totalRequirements: 2,
    matchedCount: 1,
    partialCount: 0,
    unknownCount: 1,
    findings: [
      {
        requirementId: REDIS_REQUIREMENT_ID,
        requirementText: '熟悉 Redis，并能用于高并发缓存场景',
        status: 'MATCHED',
        action: 'NONE',
        evidenceIds: [REDIS_EVIDENCE_ID],
        matchedTerms: ['redis', '缓存'],
        missingTerms: [],
        reason: '项目经历中存在可定位的 Redis 缓存实践。',
        confirmationQuestion: null,
      },
      {
        requirementId: KUBERNETES_REQUIREMENT_ID,
        requirementText: '具备 Kubernetes 生产实践',
        status: 'UNKNOWN',
        action: 'NEED_CONFIRMATION',
        evidenceIds: [],
        matchedTerms: [],
        missingTerms: ['kubernetes'],
        reason: '当前简历中未找到 Kubernetes 实践证据。',
        confirmationQuestion: '请补充真实的 Kubernetes 实践，或确认暂不具备。',
      },
    ],
  }

  return {
    jdProfile: buildArtifact(runId, 2_002, 1_002, A2_ARTIFACT_CONTRACTS.jdProfile, {
      inputArtifactIds: [2_001],
      resumeContentVersion: null,
      jdContentVersion: JD_CONTENT_VERSION,
      data: jdProfile,
    }),
    evidenceSet: buildArtifact(runId, 2_003, 1_003, A2_ARTIFACT_CONTRACTS.evidenceSet, {
      inputArtifactIds: [2_001],
      resumeContentVersion: RESUME_CONTENT_VERSION,
      jdContentVersion: null,
      data: evidenceSet,
    }),
    gapReport: buildArtifact(runId, 2_004, 1_004, A2_ARTIFACT_CONTRACTS.gapReport, {
      inputArtifactIds: [2_002, 2_003],
      resumeContentVersion: RESUME_CONTENT_VERSION,
      jdContentVersion: JD_CONTENT_VERSION,
      data: gapReport,
    }),
  }
}

export function buildValidEvidenceTrace(): AgentEvidenceTrace {
  const steps = buildA2Steps()
  const artifacts = buildValidA2Artifacts()
  return parseAgentEvidenceTrace(201, 7, {
    jdProfile: { step: requireA2Step(steps, 'ANALYZE_JD'), artifact: artifacts.jdProfile },
    evidenceSet: {
      step: requireA2Step(steps, 'EXTRACT_EVIDENCE'),
      artifact: artifacts.evidenceSet,
    },
    gapReport: { step: requireA2Step(steps, 'ANALYZE_GAP'), artifact: artifacts.gapReport },
  })
}

export function requireA2Step(steps: AgentStepDetail[], stepType: string): AgentStepDetail {
  const step = steps.find((item) => item.stepType === stepType)
  if (!step) throw new Error(`测试 Fixture 缺少步骤 ${stepType}`)
  return step
}

function buildArtifact<T>(
  runId: number,
  id: number,
  producerStepId: number,
  contract: (typeof A2_ARTIFACT_CONTRACTS)[keyof typeof A2_ARTIFACT_CONTRACTS],
  envelope: Pick<
    ToolArtifactEnvelope<T>,
    'inputArtifactIds' | 'resumeContentVersion' | 'jdContentVersion' | 'data'
  >,
): AgentArtifact<ToolArtifactEnvelope<T>> {
  return {
    id,
    runId,
    producerStepId,
    artifactType: contract.artifactType,
    artifactVersion: contract.artifactVersion,
    content: {
      toolName: contract.toolName,
      toolVersion: contract.toolVersion,
      schemaVersion: contract.schemaVersion,
      inputSchema: contract.inputSchema,
      outputSchema: contract.outputSchema,
      inputArtifactIds: envelope.inputArtifactIds,
      inputHash: INPUT_HASH,
      resumeContentVersion: envelope.resumeContentVersion,
      jdContentVersion: envelope.jdContentVersion,
      data: envelope.data,
    },
    contentHash: ARTIFACT_CONTENT_HASH,
    createdAt: '2026-07-28T12:00:01',
  }
}
