import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { PageResponse, ResumeDetail } from '../api/types'
import ResumeUploadView from './ResumeUploadView.vue'

const resumeApi = vi.hoisted(() => ({
  listResumes: vi.fn(),
  uploadResume: vi.fn(),
}))

const routerPush = vi.hoisted(() => vi.fn())

vi.mock('../api/resume', () => resumeApi)
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return { ...actual, useRouter: () => ({ push: routerPush }) }
})

function resume(overrides: Partial<ResumeDetail> = {}): ResumeDetail {
  return {
    id: 1,
    originalFilename: 'java-resume.pdf',
    storedFilename: 'stored.pdf',
    extractedText: null,
    parsedProfile: null,
    status: 'PROCESSING',
    errorMessage: null,
    createdAt: '2026-07-15T10:00:00',
    updatedAt: '2026-07-15T10:00:00',
    ...overrides,
  }
}

function page(items: ResumeDetail[]): PageResponse<ResumeDetail> {
  return {
    items,
    total: items.length,
    totalPages: items.length ? 1 : 0,
    page: 1,
    size: 10,
  }
}

describe('ResumeUploadView', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    resumeApi.listResumes.mockReset()
    resumeApi.uploadResume.mockReset()
    routerPush.mockReset()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('等待上一轮状态查询完成后才安排下一轮，避免轮询请求重叠', async () => {
    let finishSecondRequest: ((value: PageResponse<ResumeDetail>) => void) | undefined
    const secondRequest = new Promise<PageResponse<ResumeDetail>>((resolve) => {
      finishSecondRequest = resolve
    })

    resumeApi.listResumes
      .mockResolvedValueOnce(page([resume()]))
      .mockReturnValueOnce(secondRequest)
      .mockResolvedValue(page([resume()]))

    const wrapper = mount(ResumeUploadView, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    expect(resumeApi.listResumes).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1_600)
    expect(resumeApi.listResumes).toHaveBeenCalledTimes(2)

    await vi.advanceTimersByTimeAsync(10_000)
    expect(resumeApi.listResumes).toHaveBeenCalledTimes(2)

    finishSecondRequest?.(page([resume()]))
    await flushPromises()
    await vi.advanceTimersByTimeAsync(1_600)
    expect(resumeApi.listResumes).toHaveBeenCalledTimes(3)

    wrapper.unmount()
  })

  it('每页数量变化同时触发页码事件时只发送一次最新分页请求', async () => {
    resumeApi.listResumes.mockResolvedValue(page([resume({ status: 'PARSED' })]))

    const wrapper = mount(ResumeUploadView, { global: { plugins: [ElementPlus] } })
    await flushPromises()
    const pagination = wrapper.findComponent({ name: 'ElPagination' })
    expect(pagination.exists()).toBe(true)

    pagination.vm.$emit('size-change', 20)
    pagination.vm.$emit('current-change', 1)
    await vi.advanceTimersByTimeAsync(0)
    await flushPromises()

    expect(resumeApi.listResumes).toHaveBeenCalledTimes(2)
    expect(resumeApi.listResumes).toHaveBeenLastCalledWith(
      expect.objectContaining({ page: 1, size: 20 }),
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    wrapper.unmount()
  })

  it('解析完成的简历同时提供详情和岗位匹配分析入口', async () => {
    resumeApi.listResumes.mockResolvedValue(page([resume({ id: 8, status: 'PARSED' })]))

    const wrapper = mount(ResumeUploadView, { global: { plugins: [ElementPlus] } })
    await flushPromises()

    expect(wrapper.text()).toContain('查看详情')
    expect(wrapper.text()).toContain('岗位匹配分析')
    expect(wrapper.text()).toContain('删除')
    wrapper.unmount()
  })
})
