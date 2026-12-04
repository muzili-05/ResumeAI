import { apiRequest } from './http'
import type { RequestOptions, UpdateNicknameRequest, UserProfile } from './types'

// 查询当前登录用户；用户是谁由请求头里的 token 决定，所以不传任何参数
export function getMe(options: RequestOptions = {}): Promise<UserProfile> {
  return apiRequest({ method: 'GET', url: '/users/me', ...options })
}

// 修改当前登录用户的昵称，返回修改后的资料
export function updateNickname(
  request: UpdateNicknameRequest,
  options: RequestOptions = {},
): Promise<UserProfile> {
  return apiRequest({ method: 'PUT', url: '/users/me/nickname', data: request, ...options })
}
