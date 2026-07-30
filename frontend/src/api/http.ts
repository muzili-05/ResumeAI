import axios, { type AxiosRequestConfig } from 'axios'
import { clearToken, getToken } from '../auth/session'
import { createUnauthorizedHandler } from '../auth/redirect'
import { ApiBusinessError } from './errors'
import type { ApiResponse } from './types'

export const http = axios.create({
  baseURL: '/api',
  timeout: 60000,
})

const handleUnauthorized = createUnauthorizedHandler({
  clearSession: clearToken,
  getLocation: () => (typeof window === 'undefined' ? undefined : window.location),
  navigate: (target) => window.location.assign(target),
})

http.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response) => response,
  (error: unknown) => {
    if (!axios.isAxiosError(error)) {
      return Promise.reject(error)
    }
    if (error.response?.status === 401) {
      handleUnauthorized()
    }
    return Promise.reject(error)
  },
)

export async function apiRequest<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await http.request<ApiResponse<T>>(config)
  if (!response.data.success) {
    throw new ApiBusinessError(response.data.code, response.data.message)
  }
  if (response.data.data === null || response.data.data === undefined) {
    throw new ApiBusinessError('INVALID_RESPONSE', '服务返回数据格式异常')
  }
  return response.data.data
}

/**
 * 用于 DELETE 等“操作成功但没有业务数据返回”的接口。
 * 后端统一响应里的 data 可以为 null，此时不应被当作异常数据。
 */
export async function apiRequestVoid(config: AxiosRequestConfig): Promise<void> {
  const response = await http.request<ApiResponse<unknown>>(config)
  if (!response.data.success) {
    throw new ApiBusinessError(response.data.code, response.data.message)
  }
}
