import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { AiJob, ResumeDetail, ResumeOptimization } from '../api/types'
import ResumeOptimizeView from './ResumeOptimizeView.vue'

const api = vi.hoisted(() => ({ getResume: vi.fn(), createResumeOptimizationJob: vi.fn() }))
const route = vi.hoisted(() => ({ params: { id: '7' }, query: {} as Record<string, string> }))
const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }))
vi.mock('../api/resume', () => api)
vi.mock('vue-router', async (original) => ({
  ...(await original<typeof import('vue-router')>()),
  useRoute: () => route,
  useRouter: () => router,
}))

const resume: ResumeDetail = {
  id: 7,
  originalFilename: 'java.pdf',
  storedFilename: 'a.pdf',
  extractedText: 'text',
  parsedProfile: JSON.stringify({
    professionalSummary: 'Java',
    skills: ['Java'],
    experiences: [],
    education: [],
    highlights: [],
    source: 'test',
  }),
  status: 'PARSED',
  errorMessage: null,
  createdAt: '2026-01-01T00:00:00',
  updatedAt: '2026-01-01T00:00:00',
}
const result: ResumeOptimization = {
  score: 86,
  matchedSkills: ['Java'],
  missingSkills: ['Redis'],
  optimizedSummary: 'Java 后端开发。',
  rewrittenHighlights: [],
  suggestions: ['补充缓存场景。'],
  source: 'DEEPSEEK',
  requirementAnalyses: [
    {
      requirementId: 'req-1',
      requirementText: '熟悉分布式锁和并发控制',
      priority: 'MUST',
      status: 'PARTIAL',
      declaredLevel: '未明确',
      reason: '加锁有证据，续期未说明。',
      criteria: [
        {
          criterionId: 'criterion-1',
          criterionText: '锁过期与续期',
          status: 'UNKNOWN',
          evidenceIds: [],
          closestSourceText: '使用 Redis SET NX 和 Lua 实现分布式锁。',
          matchedTerms: ['SET NX', 'Lua'],
          missingTerms: ['TTL', '续期', 'Watchdog'],
          reason: '原文没有说明锁过期后的处理。',
        },
      ],
    },
  ],
  evidence: [],
}
const job: AiJob = {
  id: 99,
  jobType: 'RESUME_OPTIMIZATION',
  resumeId: 7,
  agentRunId: null,
  status: 'SUCCEEDED',
  result,
  resultSource: 'DEEPSEEK',
  errorCode: null,
  errorMessage: null,
  retryCount: 0,
  latencyMs: 10,
  createdAt: '2026-01-01T00:00:00',
  updatedAt: '2026-01-01T00:00:00',
}

describe('ResumeOptimizeView', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getResume.mockResolvedValue(resume)
    api.createResumeOptimizationJob.mockResolvedValue(job)
    router.replace.mockResolvedValue(undefined)
  })
  it('creates a direct AI job and never loads an agent run', async () => {
    const wrapper = mount(ResumeOptimizeView, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    await wrapper.find('textarea').setValue('Java 后端工程师，熟悉 Redis')
    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('开始匹配分析'))
      ?.trigger('click')
    await flushPromises()
    expect(api.createResumeOptimizationJob).toHaveBeenCalledWith(
      7,
      { jobDescription: 'Java 后端工程师，熟悉 Redis' },
      expect.any(Object),
    )
    expect(wrapper.text()).toContain('86')
    expect(wrapper.text()).not.toContain('Agent Run')
    expect(wrapper.text()).not.toContain('人工确认')
  })

  it('uses one toggle to reveal and hide the located resume source', async () => {
    const wrapper = mount(ResumeOptimizeView, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    await wrapper.find('textarea').setValue('Java 后端工程师，熟悉 Redis')
    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('开始匹配分析'))
      ?.trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('简历原文（已定位到相关段落）')
    const locate = wrapper.findAll('button').find((button) => button.text().includes('定位原文'))
    expect(locate).toBeTruthy()
    await locate?.trigger('click')
    expect(wrapper.text()).toContain('简历原文（已定位到相关段落）')
    expect(
      wrapper.findAll('button').filter((button) => button.text().includes('收起原文')),
    ).toHaveLength(1)

    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('收起原文'))
      ?.trigger('click')
    expect(wrapper.text()).not.toContain('简历原文（已定位到相关段落）')
  })
})
