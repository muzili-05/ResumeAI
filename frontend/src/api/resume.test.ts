import { beforeEach, describe, expect, it, vi } from 'vitest'
import { apiRequest, apiRequestVoid } from './http'
import {
  createResumeOptimizationJob,
  deleteResume,
  getAiJob,
  listResumes,
  optimizeResume,
  retryAiJob,
  uploadResume,
} from './resume'

vi.mock('./http', () => ({ apiRequest: vi.fn(), apiRequestVoid: vi.fn() }))

const requestMock = vi.mocked(apiRequest)
const voidRequestMock = vi.mocked(apiRequestVoid)

describe('resume API', () => {
  beforeEach(() => {
    requestMock.mockReset()
    voidRequestMock.mockReset()
  })

  it('passes pagination filters and cancellation signal to the request layer', async () => {
    const controller = new AbortController()
    const page = { items: [], total: 0, totalPages: 0, page: 2, size: 20 }
    requestMock.mockResolvedValue(page)

    await expect(
      listResumes(
        { page: 2, size: 20, status: 'PARSED', keyword: 'Java' },
        { signal: controller.signal },
      ),
    ).resolves.toBe(page)
    expect(requestMock).toHaveBeenCalledWith({
      method: 'GET',
      url: '/resumes',
      params: { page: 2, size: 20, status: 'PARSED', keyword: 'Java' },
      signal: controller.signal,
    })
  })

  it('sends uploads as multipart form data without forcing a boundary header', async () => {
    const file = new File(['resume'], 'resume.pdf', { type: 'application/pdf' })
    requestMock.mockResolvedValue({ id: 1 })

    await uploadResume(file)

    const config = requestMock.mock.calls[0]?.[0]
    expect(config?.data).toBeInstanceOf(FormData)
    expect((config?.data as FormData).get('file')).toBe(file)
    expect(config?.headers).toBeUndefined()
  })

  it('uses the delete endpoint with the cancellation signal', async () => {
    const controller = new AbortController()
    voidRequestMock.mockResolvedValue(undefined)

    await deleteResume(7, { signal: controller.signal })

    expect(voidRequestMock).toHaveBeenCalledWith({
      method: 'DELETE',
      url: '/resumes/7',
      signal: controller.signal,
    })
  })

  it('uses the supported optimization endpoint', async () => {
    requestMock.mockResolvedValue({ score: 90 })

    await optimizeResume(7, { jobDescription: 'Java 后端工程师' })

    expect(requestMock).toHaveBeenCalledWith({
      method: 'POST',
      url: '/resumes/7/optimize',
      data: { jobDescription: 'Java 后端工程师' },
    })
  })

  it('creates and polls an AI optimization job', async () => {
    requestMock.mockResolvedValue({ id: 88, status: 'PENDING' })

    await createResumeOptimizationJob(7, { jobDescription: 'Java 后端工程师' })
    await getAiJob(88)
    await retryAiJob(88)

    expect(requestMock).toHaveBeenNthCalledWith(1, {
      method: 'POST',
      url: '/ai-jobs/resume-optimization/7',
      data: { jobDescription: 'Java 后端工程师' },
    })
    expect(requestMock).toHaveBeenNthCalledWith(2, {
      method: 'GET',
      url: '/ai-jobs/88',
    })
    expect(requestMock).toHaveBeenNthCalledWith(3, {
      method: 'POST',
      url: '/ai-jobs/88/retry',
    })
  })
})
