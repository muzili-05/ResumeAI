import axios from 'axios'

const DEFAULT_ERROR_MESSAGE = '操作失败，请稍后重试'

interface ApiErrorPayload {
  code?: unknown
  message?: unknown
}

export class ApiBusinessError extends Error {
  constructor(
    readonly code: string,
    message: string,
  ) {
    super(message)
    this.name = 'ApiBusinessError'
  }
}

function readApiPayload(value: unknown): ApiErrorPayload | undefined {
  return typeof value === 'object' && value !== null ? (value as ApiErrorPayload) : undefined
}

function readNonBlankString(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined
}

export function getErrorCode(error: unknown): string | undefined {
  if (error instanceof ApiBusinessError) {
    return error.code
  }
  if (!axios.isAxiosError(error)) {
    return undefined
  }
  return readNonBlankString(readApiPayload(error.response?.data)?.code)
}

export function getErrorMessage(error: unknown, fallback = DEFAULT_ERROR_MESSAGE): string {
  if (error instanceof ApiBusinessError) {
    return error.message
  }

  if (axios.isAxiosError(error)) {
    const serverMessage = readNonBlankString(readApiPayload(error.response?.data)?.message)
    if (serverMessage) {
      return serverMessage
    }
    if (error.code === 'ECONNABORTED') {
      return '请求超时，请稍后重试'
    }
    if (!error.response) {
      return '网络连接失败，请检查网络后重试'
    }
  }

  return fallback
}
