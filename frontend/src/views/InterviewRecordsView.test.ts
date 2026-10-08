import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { InterviewSession } from '../api/types'
import InterviewRecordsView from './InterviewRecordsView.vue'

const api = vi.hoisted(() => ({
  listInterviewSessions: vi.fn(),
  getInterviewSession: vi.fn(),
}))

vi.mock('../api', async (original) => ({
  ...(await original<typeof import('../api')>()),
  listInterviewSessions: api.listInterviewSessions,
  getInterviewSession: api.getInterviewSession,
}))

const session: InterviewSession = {
  id: 18,
  resumeId: 7,
  jobDescription: 'Java 后端工程师\n熟悉 Spring Boot',
  status: 'COMPLETED',
  currentQuestion: null,
  overallScore: 82,
  summary: '基础扎实，项目证据还可以更具体。',
  startedAt: '2026-09-17T09:00:00',
  finishedAt: '2026-09-17T09:20:00',
  turns: [
    {
      id: 101,
      turnNo: 1,
      question: '请说明项目中的缓存设计。',
      answer: '使用 Redis 缓存热点数据，并设置合理过期时间。',
      score: 82,
      feedback: '回答包含方案，但缺少量化效果。',
      strengths: ['说明了缓存用途'],
      improvements: ['补充命中率和一致性处理'],
      evaluationSource: 'DEEPSEEK',
      createTime: '2026-09-17T09:10:00',
    },
  ],
}

describe('InterviewRecordsView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.listInterviewSessions.mockResolvedValue([{ ...session, turns: [] }])
    api.getInterviewSession.mockResolvedValue(session)
  })

  it('只读展示模拟面试保存的问答与模型评分', async () => {
    const wrapper = mount(InterviewRecordsView, { global: { plugins: [ElementPlus] } })
    await flushPromises()

    expect(api.listInterviewSessions).toHaveBeenCalledOnce()
    expect(api.getInterviewSession).toHaveBeenCalledWith(18, expect.any(Object))
    expect(wrapper.text()).toContain('Java 后端工程师')
    expect(wrapper.text()).toContain('请说明项目中的缓存设计。')
    expect(wrapper.text()).toContain('82 分')
    expect(wrapper.text()).toContain('AI 评分')
    expect(wrapper.find('textarea').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('保存记录')
  })
})
