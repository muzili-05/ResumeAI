import type { AiJobStatus, ResumeProfile, ResumeStatus } from '../api/types'
import { dateLocale, t, type Message } from '../i18n'

/** 岗位匹配没有分数时显示的状态；有分数的直接显示分数，所以“成功却没分数”就是结果无效。 */
export const AI_JOB_STATUS_LABELS: Record<AiJobStatus, Message> = {
  PENDING: '排队中',
  RUNNING: '分析中',
  WAITING_HUMAN: '待确认',
  SUCCEEDED: '结果无效',
  FAILED: '失败',
  CANCELLED: '已取消',
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function isStringArray(value: unknown): value is string[] {
  return Array.isArray(value) && value.every((item) => typeof item === 'string')
}

export function parseResumeProfile(raw: string | null | undefined): ResumeProfile | null {
  if (!raw) return null

  try {
    const value: unknown = JSON.parse(raw)
    if (
      !isRecord(value) ||
      typeof value.professionalSummary !== 'string' ||
      !isStringArray(value.skills) ||
      !isStringArray(value.experiences) ||
      !isStringArray(value.education) ||
      !isStringArray(value.highlights) ||
      typeof value.source !== 'string'
    ) {
      return null
    }

    return {
      professionalSummary: value.professionalSummary,
      skills: value.skills,
      experiences: value.experiences,
      education: value.education,
      highlights: value.highlights,
      source: value.source,
    }
  } catch {
    return null
  }
}

export function statusType(status: ResumeStatus): 'success' | 'danger' | 'warning' {
  return status === 'PARSED' ? 'success' : status === 'FAILED' ? 'danger' : 'warning'
}

export function statusLabel(status: ResumeStatus): string {
  const labels: Record<ResumeStatus, Message> = {
    PROCESSING: '解析中',
    PARSED: '已完成',
    FAILED: '失败',
  }
  return t(labels[status])
}

export function formatDate(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat(dateLocale(), {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}
