import { describe, expect, it } from 'vitest'
import {
  buildA2Steps,
  buildValidA2Artifacts,
  KUBERNETES_REQUIREMENT_ID,
  REDIS_EVIDENCE_ID,
  REDIS_REQUIREMENT_ID,
  requireA2Step,
} from '../test/agentEvidenceFixtures'
import {
  AgentEvidenceContractError,
  parseAgentEvidenceTrace,
  type TraceArtifactBundle,
} from './agentEvidence'

describe('Agent evidence artifact contract', () => {
  it('校验三类产物并按 JD order 建立可追溯链路', () => {
    const artifacts = buildValidA2Artifacts()
    artifacts.jdProfile.content.data.requirements.reverse()

    const trace = parse(artifacts)

    expect(trace.items.map((item) => item.requirement.requirementId)).toEqual([
      REDIS_REQUIREMENT_ID,
      KUBERNETES_REQUIREMENT_ID,
    ])
    expect(trace.items[0].evidence.map((item) => item.evidenceId)).toEqual([REDIS_EVIDENCE_ID])
    expect(trace.items[1].finding).toMatchObject({
      status: 'UNKNOWN',
      action: 'NEED_CONFIRMATION',
      evidenceIds: [],
    })
    expect(trace).toMatchObject({
      score: 62,
      totalRequirements: 2,
      matchedCount: 1,
      unknownCount: 1,
    })
  })

  it.each([
    ['toolName', 'unregistered-tool'],
    ['toolVersion', '9.9.9'],
    ['schemaVersion', '2.0.0'],
    ['inputSchema', 'career-agent.unknown-input'],
    ['outputSchema', 'career-agent.unknown-output'],
  ] as const)('拒绝不受信任的 envelope %s', (field, value) => {
    const artifacts = buildValidA2Artifacts()
    artifacts.jdProfile.content[field] = value

    expect(() => parse(artifacts)).toThrow(AgentEvidenceContractError)
  })

  it('拒绝 Artifact 类型、版本、Run 或生产 Step 不一致', () => {
    const invalidType = buildValidA2Artifacts()
    invalidType.jdProfile.artifactType = 'FINAL_REPORT'
    expect(() => parse(invalidType)).toThrow(AgentEvidenceContractError)

    const invalidVersion = buildValidA2Artifacts()
    invalidVersion.evidenceSet.artifactVersion = 2
    expect(() => parse(invalidVersion)).toThrow(AgentEvidenceContractError)

    const invalidRun = buildValidA2Artifacts()
    invalidRun.gapReport.runId = 999
    expect(() => parse(invalidRun)).toThrow(AgentEvidenceContractError)

    const invalidStep = buildValidA2Artifacts()
    invalidStep.jdProfile.producerStepId = 9_999
    expect(() => parse(invalidStep)).toThrow(AgentEvidenceContractError)

    const invalidOutputId = buildValidA2Artifacts()
    invalidOutputId.jdProfile.id = 9_999
    expect(() => parse(invalidOutputId)).toThrow('产物编号与步骤输出不一致')
  })

  it('拒绝 Gap Report 引用不存在的 evidenceId', () => {
    const artifacts = buildValidA2Artifacts()
    artifacts.gapReport.content.data.findings[0].evidenceIds = [`ev_${'f'.repeat(64)}`]

    expect(() => parse(artifacts)).toThrow('差距结论引用了不存在的简历证据')
  })

  it('拒绝把没有证据的结论标成 MATCHED 或 PARTIAL', () => {
    const matched = buildValidA2Artifacts()
    matched.gapReport.content.data.findings[0].evidenceIds = []
    expect(() => parse(matched)).toThrow('MATCHED 结论必须有证据')

    const partial = buildValidA2Artifacts()
    partial.gapReport.content.data.findings[0].status = 'PARTIAL'
    partial.gapReport.content.data.findings[0].evidenceIds = []
    partial.gapReport.content.data.matchedCount = 0
    partial.gapReport.content.data.partialCount = 1
    expect(() => parse(partial)).toThrow('PARTIAL 结论必须至少引用一条证据')
  })

  it('允许 PARTIAL 引用已有证据，同时把未覆盖要素标记为待确认', () => {
    const artifacts = buildValidA2Artifacts()
    const finding = artifacts.gapReport.content.data.findings[0]
    finding.status = 'PARTIAL'
    finding.action = 'NEED_CONFIRMATION'
    finding.missingTerms = ['高并发']
    finding.confirmationQuestion = '请补充真实的高并发实践，或确认尚无相关经历。'
    artifacts.gapReport.content.data.matchedCount = 0
    artifacts.gapReport.content.data.partialCount = 1

    const trace = parse(artifacts)

    expect(trace.items[0].finding).toMatchObject({
      status: 'PARTIAL',
      action: 'NEED_CONFIRMATION',
      evidenceIds: [REDIS_EVIDENCE_ID],
    })
  })

  it('强制 UNKNOWN 无证据且进入 NEED_CONFIRMATION', () => {
    const withEvidence = buildValidA2Artifacts()
    withEvidence.gapReport.content.data.findings[1].evidenceIds = [REDIS_EVIDENCE_ID]
    expect(() => parse(withEvidence)).toThrow('UNKNOWN 结论必须无证据')

    const noConfirmation = buildValidA2Artifacts()
    noConfirmation.gapReport.content.data.findings[1].action = 'NONE'
    expect(() => parse(noConfirmation)).toThrow('UNKNOWN 结论必须无证据')
  })

  it('拒绝统计数量、JD 文本或 Artifact 依赖关系不一致', () => {
    const invalidCount = buildValidA2Artifacts()
    invalidCount.gapReport.content.data.unknownCount = 0
    expect(() => parse(invalidCount)).toThrow('差距结论统计与明细不一致')

    const invalidText = buildValidA2Artifacts()
    invalidText.gapReport.content.data.findings[0].requirementText = '伪造的 JD 条目'
    expect(() => parse(invalidText)).toThrow('未知或不一致的 JD 条目')

    const invalidDependency = buildValidA2Artifacts()
    invalidDependency.gapReport.content.inputArtifactIds = [2_002, 9_999]
    expect(() => parse(invalidDependency)).toThrow('差距工具输入产物集合不完整')
  })

  it('拒绝跨简历或跨内容版本拼接产物', () => {
    const invalidResume = buildValidA2Artifacts()
    invalidResume.evidenceSet.content.data.resumeId = 8
    expect(() => parse(invalidResume)).toThrow('简历编号与当前运行不一致')

    const invalidVersion = buildValidA2Artifacts()
    invalidVersion.gapReport.content.resumeContentVersion = `rv_${'e'.repeat(64)}`
    expect(() => parse(invalidVersion)).toThrow('使用了不同版本的 JD 或简历')
  })
})

function parse(artifacts: ReturnType<typeof buildValidA2Artifacts>) {
  const steps = buildA2Steps()
  const bundle: TraceArtifactBundle = {
    jdProfile: { step: requireA2Step(steps, 'ANALYZE_JD'), artifact: artifacts.jdProfile },
    evidenceSet: {
      step: requireA2Step(steps, 'EXTRACT_EVIDENCE'),
      artifact: artifacts.evidenceSet,
    },
    gapReport: { step: requireA2Step(steps, 'ANALYZE_GAP'), artifact: artifacts.gapReport },
  }
  return parseAgentEvidenceTrace(201, 7, bundle)
}
