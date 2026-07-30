import { describe, expect, it } from 'vitest'
import type { HumanConfirmation } from '../api/types'
import {
  HumanConfirmationContractError,
  parseHumanConfirmationAnswer,
  parseHumanConfirmationList,
} from './humanConfirmation'

function confirmation(overrides: Partial<HumanConfirmation> = {}): HumanConfirmation {
  return {
    id: 41,
    runId: 201,
    stepId: 407,
    assessmentArtifactId: 501,
    claimId: `claim_${'a'.repeat(64)}`,
    claimType: 'SUMMARY',
    claimIndex: 0,
    claimText: '使用 Kafka 构建高吞吐消息链路',
    claimTextSha256: 'b'.repeat(64),
    reasonCode: 'NO_SINGLE_EVIDENCE_COVERS_CLAIM',
    question: '该表述是否属实？',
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

describe('human confirmation contract', () => {
  it('接受与当前 Run 匹配的服务端确认列表', () => {
    const parsed = parseHumanConfirmationList(
      { runId: 201, runStatus: 'WAITING_HUMAN', confirmations: [confirmation()] },
      201,
    )

    expect(parsed.confirmations[0].claimText).toContain('Kafka')
  })

  it('拒绝跨 Run、重复 Claim 和非法哈希，避免展示不可信文本', () => {
    const invalidValues = [
      { runId: 202, runStatus: 'WAITING_HUMAN', confirmations: [] },
      {
        runId: 201,
        runStatus: 'WAITING_HUMAN',
        confirmations: [confirmation(), confirmation({ id: 42 })],
      },
      {
        runId: 201,
        runStatus: 'WAITING_HUMAN',
        confirmations: [confirmation({ claimTextSha256: 'not-a-hash' })],
      },
    ]

    invalidValues.forEach((value) =>
      expect(() => parseHumanConfirmationList(value, 201)).toThrow(HumanConfirmationContractError),
    )
  })

  it('回答结果必须匹配本次 Run、确认项、版本和决定', () => {
    const valid = {
      confirmation: confirmation({
        status: 'ANSWERED',
        version: 2,
        decision: 'CONFIRM',
        answeredTime: '2026-07-30T12:01:00',
      }),
      runStatus: 'RUNNING',
      runResumed: true,
    }

    expect(parseHumanConfirmationAnswer(valid, 201, 41, 1, 'CONFIRM').runResumed).toBe(true)
    expect(() =>
      parseHumanConfirmationAnswer(
        {
          ...valid,
          confirmation: { ...valid.confirmation, decision: 'REMOVE' },
        },
        201,
        41,
        1,
        'CONFIRM',
      ),
    ).toThrow(HumanConfirmationContractError)
  })
})
