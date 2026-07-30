import { AxiosError } from 'axios'
import { describe, expect, it } from 'vitest'
import { ApiBusinessError, getErrorCode, getErrorMessage } from './errors'

describe('API error helpers', () => {
  it('uses the backend business code and message', () => {
    const error = new AxiosError('Bad Request', undefined, undefined, undefined, {
      data: { success: false, data: null, code: 'VALIDATION_ERROR', message: '用户名不能为空' },
      status: 400,
      statusText: 'Bad Request',
      headers: {},
      config: { headers: new AxiosError().config?.headers ?? {} },
    })

    expect(getErrorCode(error)).toBe('VALIDATION_ERROR')
    expect(getErrorMessage(error)).toBe('用户名不能为空')
  })

  it('returns stable messages for timeout and network failures', () => {
    expect(getErrorMessage(new AxiosError('timeout', 'ECONNABORTED'))).toBe('请求超时，请稍后重试')
    expect(getErrorMessage(new AxiosError('Network Error'))).toBe('网络连接失败，请检查网络后重试')
  })

  it('supports a business failure returned with a successful HTTP status', () => {
    const error = new ApiBusinessError('RESUME_NOT_FOUND', '简历不存在')

    expect(getErrorCode(error)).toBe('RESUME_NOT_FOUND')
    expect(getErrorMessage(error)).toBe('简历不存在')
  })

  it('does not expose an unexpected exception message to users', () => {
    expect(getErrorMessage(new Error('database connection details'), '加载失败')).toBe('加载失败')
  })
})
