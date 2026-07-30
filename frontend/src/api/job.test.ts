import { beforeEach, describe, expect, it, vi } from 'vitest'
import { apiRequest } from './http'
import { createBrowserImportToken, getImportedJob, listImportedJobs } from './job'

vi.mock('./http', () => ({ apiRequest: vi.fn() }))

const requestMock = vi.mocked(apiRequest)

describe('job import API', () => {
  beforeEach(() => requestMock.mockReset())

  it('creates a short-lived browser import token', async () => {
    requestMock.mockResolvedValue({ token: 'token', expiresAt: '2026-07-18T12:00:00Z' })

    await createBrowserImportToken()

    expect(requestMock).toHaveBeenCalledWith({ method: 'POST', url: '/browser/import-token' })
  })

  it('lists and reads imported jobs through authenticated APIs', async () => {
    requestMock.mockResolvedValue([])

    await listImportedJobs()
    await getImportedJob(9)

    expect(requestMock).toHaveBeenNthCalledWith(1, { method: 'GET', url: '/job-imports' })
    expect(requestMock).toHaveBeenNthCalledWith(2, { method: 'GET', url: '/job-imports/9' })
  })
})
