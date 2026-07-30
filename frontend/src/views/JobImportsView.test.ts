import ElementPlus from 'element-plus'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import JobImportsView from './JobImportsView.vue'

const jobApi = vi.hoisted(() => ({ createBrowserImportToken: vi.fn(), listImportedJobs: vi.fn() }))
const resumeApi = vi.hoisted(() => ({ listResumes: vi.fn() }))
const routerPush = vi.hoisted(() => vi.fn())

vi.mock('../api/job', () => jobApi)
vi.mock('../api/resume', () => resumeApi)
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>()
  return { ...actual, useRouter: () => ({ push: routerPush }) }
})

describe('JobImportsView', () => {
  beforeEach(() => {
    jobApi.createBrowserImportToken.mockReset()
    jobApi.listImportedJobs.mockReset()
    resumeApi.listResumes.mockReset()
    routerPush.mockReset()
  })

  it('lists imported jobs and hands a selected job to resume matching', async () => {
    jobApi.listImportedJobs.mockResolvedValue([
      {
        id: 9,
        jobTitle: 'Java 后端实习生',
        companyName: '示例科技',
        jobDescription: 'Java',
        sourceUrl: null,
        createdAt: '2026-07-18T10:00:00',
      },
    ])
    resumeApi.listResumes.mockResolvedValue({
      items: [{ id: 7, originalFilename: 'resume.pdf' }],
      total: 1,
      totalPages: 1,
      page: 1,
      size: 50,
    })
    const wrapper = mount(JobImportsView, { global: { plugins: [ElementPlus] } })
    await flushPromises()

    expect(wrapper.text()).toContain('Java 后端实习生')
    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('匹配简历'))
      ?.trigger('click')

    expect(routerPush).toHaveBeenCalledWith(
      expect.objectContaining({ params: { id: 7 }, query: { jobId: 9 } }),
    )
    wrapper.unmount()
  })
})
