import type { ResumeProfile, ResumeStatus } from '../api/types'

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
  const labels: Record<ResumeStatus, string> = {
    PROCESSING: '解析中',
    PARSED: '已完成',
    FAILED: '失败',
  }
  return labels[status]
}

export function formatDate(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}
