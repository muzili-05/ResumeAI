import axios, { type AxiosRequestConfig } from 'axios'
import { clearToken, getToken, setToken } from '../auth/session'
import { createUnauthorizedHandler } from '../auth/redirect'
import { ApiBusinessError } from './errors'
import type { ApiResponse, AuthResult } from './types'
import { t } from '../i18n'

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

// 正在进行的刷新；多个请求同时 401 时共用它，只发一次刷新请求
let refreshing: Promise<void> | null = null

/** 用 HttpOnly Cookie 里的刷新 token 换新的访问 token；用原始 axios 发，避免刷新失败又触发下面的拦截器。 */
function refreshAccessToken(): Promise<void> {
  refreshing ??= axios
    .post<ApiResponse<AuthResult>>('/api/auth/refresh', null, { timeout: 10000 })
    .then((response) => setToken(response.data.data!.token))
    .finally(() => {
      refreshing = null
    })
  return refreshing
}

// 已经刷新并重发过的请求带这个标记，再收到 401 就不再刷新，避免死循环
interface RetryableConfig extends AxiosRequestConfig {
  retried?: boolean
}

http.interceptors.response.use(
  (response) => response,
  async (error: unknown) => {
    if (!axios.isAxiosError(error) || error.response?.status !== 401 || !error.config) {
      return Promise.reject(error)
    }
    const config: RetryableConfig = error.config
    // 登录、注册的 401 是用户名或密码错误，和登录态无关
    if (config.url === '/auth/login' || config.url === '/auth/register') {
      return Promise.reject(error)
    }
    if (config.retried) {
      handleUnauthorized()
      return Promise.reject(error)
    }

    try {
      // 请求用的是旧 token，而别的请求已经刷新过：直接用新 token 重发，不再刷新
      if (config.headers?.Authorization === `Bearer ${getToken()}`) {
        await refreshAccessToken()
      }
    } catch (refreshError: unknown) {
      // 只有刷新也返回 401 才算登录失效；503 或网络错误保留 token，把错误交给页面提示
      if (axios.isAxiosError(refreshError) && refreshError.response?.status === 401) {
        handleUnauthorized()
      }
      return Promise.reject(refreshError)
    }
    return http.request({ ...config, retried: true } as RetryableConfig)
  },
)

export async function apiRequest<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await http.request<ApiResponse<T>>(config)
  if (!response.data.success) {
    throw new ApiBusinessError(response.data.code, response.data.message)
  }
  if (response.data.data === null || response.data.data === undefined) {
    throw new ApiBusinessError('INVALID_RESPONSE', t('服务返回数据格式异常'))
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
