import { apiRequest, apiRequestVoid } from './http'
import type {
  AuthResult,
  LoginRequest,
  PublicKeyResult,
  RegisterRequest,
  RequestOptions,
} from './types'

/** 取后端 RSA 公钥，用 RSA-OAEP(SHA-256) 加密密码，返回 Base64 密文；每次提交都现取，后端换钥后不用刷新页面。 */
async function encryptPassword(password: string, options: RequestOptions): Promise<string> {
  const { publicKey } = await apiRequest<PublicKeyResult>({
    method: 'GET',
    url: '/auth/public-key',
    ...options,
  })
  const der = Uint8Array.from(atob(publicKey), (char) => char.charCodeAt(0))
  const key = await crypto.subtle.importKey(
    'spki',
    der,
    { name: 'RSA-OAEP', hash: 'SHA-256' },
    false,
    ['encrypt'],
  )
  const encrypted = await crypto.subtle.encrypt(
    { name: 'RSA-OAEP' },
    key,
    new TextEncoder().encode(password),
  )
  return btoa(String.fromCharCode(...new Uint8Array(encrypted)))
}

/** 登录：密码加密后再提交。 */
export async function login(request: LoginRequest, options: RequestOptions = {}): Promise<AuthResult> {
  const password = await encryptPassword(request.password, options)
  return apiRequest({ method: 'POST', url: '/auth/login', data: { ...request, password }, ...options })
}

/** 注册：密码加密后再提交。 */
export async function register(
  request: RegisterRequest,
  options: RequestOptions = {},
): Promise<AuthResult> {
  const password = await encryptPassword(request.password, options)
  return apiRequest({ method: 'POST', url: '/auth/register', data: { ...request, password }, ...options })
}

/** 退出登录：让后端删除登录态；超时设短，后端没响应时不让用户干等。 */
export function logout(): Promise<void> {
  return apiRequestVoid({ method: 'POST', url: '/auth/logout', timeout: 5000 })
}
