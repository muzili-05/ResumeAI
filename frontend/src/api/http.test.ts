import { AxiosHeaders, type AxiosResponse } from 'axios'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { ApiBusinessError } from './errors'
import { apiRequest, apiRequestVoid, http } from './http'
import type { ApiResponse } from './types'

function axiosResponse<T>(data: ApiResponse<T>): AxiosResponse<ApiResponse<T>> {
  return {
    data,
    status: 200,
    statusText: 'OK',
    headers: new AxiosHeaders(),
    config: { headers: new AxiosHeaders() },
  }
}

describe('apiRequest', () => {
  afterEach(() => vi.restoreAllMocks())

  it('unwraps successful business data', async () => {
    vi.spyOn(http, 'request').mockResolvedValue(
      axiosResponse({ success: true, data: { id: 7 }, code: 'SUCCESS', message: '操作成功' }),
    )

    await expect(apiRequest<{ id: number }>({ url: '/test' })).resolves.toEqual({ id: 7 })
  })

  it('turns a failed 200 response into a business error', async () => {
    vi.spyOn(http, 'request').mockResolvedValue(
      axiosResponse({
        success: false,
        data: null,
        code: 'RESUME_NOT_FOUND',
        message: '简历不存在',
      }),
    )

    await expect(apiRequest({ url: '/test' })).rejects.toEqual(
      new ApiBusinessError('RESUME_NOT_FOUND', '简历不存在'),
    )
  })

  it('rejects a malformed successful response with missing data', async () => {
    const malformed = {
      success: true,
      data: null,
      code: 'SUCCESS',
      message: '操作成功',
    } as unknown as ApiResponse<string>
    vi.spyOn(http, 'request').mockResolvedValue(axiosResponse(malformed))

    await expect(apiRequest<string>({ url: '/test' })).rejects.toMatchObject({
      code: 'INVALID_RESPONSE',
    })
  })

  it('accepts a successful response without business data for delete-like requests', async () => {
    vi.spyOn(http, 'request').mockResolvedValue(
      axiosResponse({ success: true, data: null, code: 'SUCCESS', message: '操作成功' }),
    )

    await expect(apiRequestVoid({ method: 'DELETE', url: '/resumes/7' })).resolves.toBeUndefined()
  })
})
