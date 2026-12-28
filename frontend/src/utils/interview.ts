import type { InterviewSession } from '../api/types'
import { t } from '../i18n'

/** 已出分的面试的平均分，四舍五入；一场都没出分时返回 null。 */
export function averageScoreOf(sessions: InterviewSession[]): number | null {
  const scores = sessions
    .map((session) => session.overallScore)
    .filter((score): score is number => score != null)
  if (!scores.length) return null
  return Math.round(scores.reduce((total, score) => total + score, 0) / scores.length)
}

/** 面试状态的显示文字。 */
export function statusLabel(status: string): string {
  if (status === 'COMPLETED') return t('已完成')
  if (status === 'ACTIVE') return t('进行中')
  return status
}

/** 面试状态对应的标签颜色。 */
export function statusType(status: string): 'success' | 'primary' | 'info' {
  if (status === 'COMPLETED') return 'success'
  if (status === 'ACTIVE') return 'primary'
  return 'info'
}

/** 取 JD 第一行当岗位名，过长截断。 */
export function roleSummary(jobDescription: string): string {
  const firstLine = jobDescription
    .split(/\r?\n/)
    .map((line) => line.trim())
    .find(Boolean)
  if (!firstLine) return t('未填写岗位名称')
  return firstLine.length > 36 ? `${firstLine.slice(0, 36)}…` : firstLine
}
