import ElementPlus from 'element-plus'
import { flushPromises, shallowMount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useRoute } from 'vue-router'
import type { ResumeDetail } from '../api/types'
import ResumeDetailView from './ResumeDetailView.vue'

const resumeApi = vi.hoisted(() => ({ getResume: vi.fn() }))
const routeState = vi.hoisted(() => ({ params: { id: '7' } }))
const routerPush = vi.hoisted(() => vi.fn())

vi.mock('../api/resume', () => resumeApi)
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  const { reactive } = await import('vue')
  const reactiveRoute = reactive(routeState)
  return {
    ...actual,
    useRoute: () => reactiveRoute,
    useRouter: () => ({ push: routerPush }),
  }
})

function parsedResume(overrides: Partial<ResumeDetail> = {}): ResumeDetail {
  return {
    id: 7,
    originalFilename: 'java-resume.pdf',
    storedFilename: 'stored.pdf',
    extractedText: 'resume text',
    parsedProfile: JSON.stringify({
      professionalSummary: 'Java 后端开发实习生',
      skills: ['Java', 'Spring Boot'],
      experiences: ['完成简历解析项目'],
      education: ['本科'],
      highlights: ['使用 Redis 缓存'],
      source: 'mock',
    }),
    status: 'PARSED',
    errorMessage: null,
    createdAt: '2026-07-15T10:00:00',
    updatedAt: '2026-07-15T10:00:00',
    ...overrides,
  }
}

describe('ResumeDetailView', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    routeState.params.id = '7'
    resumeApi.getResume.mockReset()
    routerPush.mockReset()
  })

  afterEach(() => vi.useRealTimers())

  it('在独立详情页展示结构化结果和 JD 优化入口', async () => {
    resumeApi.getResume.mockResolvedValue(parsedResume())
    const wrapper = shallowMount(ResumeDetailView, { global: { plugins: [ElementPlus] } })
    await flushPromises()

    expect(wrapper.text()).toContain('AI 结构化简历')
    expect(wrapper.text()).toContain('进入 JD 优化')
    wrapper.unmount()
  })

  it('解析中时在详情页串行轮询', async () => {
    let finishSecondRequest: ((value: ResumeDetail) => void) | undefined
    const secondRequest = new Promise<ResumeDetail>((resolve) => {
      finishSecondRequest = resolve
    })
    resumeApi.getResume
      .mockResolvedValueOnce(parsedResume({ status: 'PROCESSING', parsedProfile: null }))
      .mockReturnValueOnce(secondRequest)
      .mockResolvedValue(parsedResume({ status: 'PROCESSING', parsedProfile: null }))

    const wrapper = shallowMount(ResumeDetailView, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    await vi.advanceTimersByTimeAsync(1_600)
    expect(resumeApi.getResume).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(5_000)
    expect(resumeApi.getResume).toHaveBeenCalledTimes(2)

    finishSecondRequest?.(parsedResume({ status: 'PROCESSING', parsedProfile: null }))
    await flushPromises()
    wrapper.unmount()
  })

  it('切换到无效编号时取消旧查询，迟到结果不能恢复旧简历', async () => {
    let finish: ((value: ResumeDetail) => void) | undefined
    resumeApi.getResume.mockReturnValue(
      new Promise<ResumeDetail>((resolve) => {
        finish = resolve
      }),
    )
    const wrapper = shallowMount(ResumeDetailView, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    const signal = resumeApi.getResume.mock.calls[0]![1].signal as AbortSignal

    useRoute().params.id = 'invalid'
    await flushPromises()
    expect(signal.aborted).toBe(true)
    finish?.(parsedResume())
    await flushPromises()
    await vi.advanceTimersByTimeAsync(5_000)

    expect(wrapper.findComponent({ name: 'ElAlert' }).props('title')).toContain('简历编号无效')
    expect(wrapper.text()).not.toContain('AI 结构化简历')
    expect(resumeApi.getResume).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
})
