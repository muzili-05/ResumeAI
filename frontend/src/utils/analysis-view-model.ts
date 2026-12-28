import type {
  EvidenceReference,
  RequirementAnalysis,
  RequirementMatchStatus,
  RequirementPriority,
  ResumeOptimization,
} from '../api/types'
import { t, type Message } from '../i18n'

export interface AnalysisWorkspace {
  requirements: RequirementAnalysis[]
  evidenceById: Map<string, EvidenceReference>
  counts: Record<RequirementMatchStatus, number>
}

function legacyRequirement(
  text: string,
  index: number,
  status: RequirementMatchStatus,
): RequirementAnalysis {
  return {
    requirementId: `legacy-${index}`,
    requirementText: text,
    priority: index < 3 ? 'MUST' : 'IMPORTANT',
    status,
    declaredLevel: t('未明确'),
    reason:
      status === 'MATCHED'
        ? t('旧版分析结果标记为已匹配，但没有可定位的原文证据。')
        : t('旧版分析结果标记为待补强，建议重新执行分析以生成证据链。'),
    criteria: [
      {
        criterionId: `legacy-${index}-criterion`,
        criterionText: t('{text} 的简历表达', { text }),
        status,
        evidenceIds: [],
        closestSourceText: '',
        matchedTerms: status === 'MATCHED' ? [text] : [],
        missingTerms: status === 'UNKNOWN' ? [text] : [],
        reason: t('该结果来自旧版任务，暂无原文位置。'),
      },
    ],
  }
}

export function buildAnalysisWorkspace(result: ResumeOptimization): AnalysisWorkspace {
  const supplied = result.requirementAnalyses?.filter((item) => item.requirementText) ?? []
  const requirements = supplied.length
    ? supplied
    : [
        ...result.matchedSkills.map((skill, index) => legacyRequirement(skill, index, 'MATCHED')),
        ...result.missingSkills.map((skill, index) =>
          legacyRequirement(skill, result.matchedSkills.length + index, 'UNKNOWN'),
        ),
      ]
  const evidenceById = new Map(
    (result.evidence ?? []).map((item) => [item.evidenceId, item] as const),
  )
  const counts: Record<RequirementMatchStatus, number> = {
    MATCHED: 0,
    PARTIAL: 0,
    UNKNOWN: 0,
  }
  requirements.forEach((item) => {
    counts[item.status] += 1
  })
  return { requirements, evidenceById, counts }
}

export const priorityOrder: RequirementPriority[] = ['MUST', 'IMPORTANT', 'BONUS']

export const priorityLabel: Record<RequirementPriority, Message> = {
  MUST: '必须要求',
  IMPORTANT: '重要要求',
  BONUS: '加分项',
}

export const statusLabel: Record<RequirementMatchStatus, Message> = {
  MATCHED: '已覆盖',
  PARTIAL: '部分匹配',
  UNKNOWN: '未说明',
}
