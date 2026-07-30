import { apiRequest } from './http'
import type { AuthResult, LoginRequest, RegisterRequest, RequestOptions } from './types'

export function login(request: LoginRequest, options: RequestOptions = {}): Promise<AuthResult> {
  return apiRequest({ method: 'POST', url: '/auth/login', data: request, ...options })
}

export function register(
  request: RegisterRequest,
  options: RequestOptions = {},
): Promise<AuthResult> {
  return apiRequest({ method: 'POST', url: '/auth/register', data: request, ...options })
}
