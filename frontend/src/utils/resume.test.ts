import { describe, expect, it } from 'vitest'
import { parseResumeProfile, statusLabel } from './resume'

describe('resume utilities', () => {
  it('只接受符合页面约定的结构化简历 JSON', () => {
    expect(
      parseResumeProfile(
        JSON.stringify({
          professionalSummary: 'Java 后端开发实习生',
          skills: ['Java'],
          experiences: [],
          education: [],
          highlights: [],
          source: 'mock',
        }),
      ),
    ).toMatchObject({ professionalSummary: 'Java 后端开发实习生' })
    expect(parseResumeProfile('{"skills":"Java"}')).toBeNull()
  })

  it('将后端解析状态转换为用户可读文字', () => {
    expect(statusLabel('PROCESSING')).toBe('解析中')
    expect(statusLabel('PARSED')).toBe('已完成')
    expect(statusLabel('FAILED')).toBe('失败')
  })
})
