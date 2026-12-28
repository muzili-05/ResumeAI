import { apiRequest, apiRequestVoid } from './http'
import type { KnowledgeDocument, PageResponse, RequestOptions } from './types'

/** 分页查询本人的知识库文档，新的在前。 */
export function listKnowledge(
  query: { page: number; size: number },
  options: RequestOptions = {},
): Promise<PageResponse<KnowledgeDocument>> {
  return apiRequest({ method: 'GET', url: '/knowledge', params: query, ...options })
}

/** 上传一份文档，向量化在后台进行。 */
export function uploadKnowledge(file: File): Promise<KnowledgeDocument> {
  const formData = new FormData()
  formData.append('file', file)
  return apiRequest({ method: 'POST', url: '/knowledge', data: formData })
}

/** 删除文档，向量在后台清理。 */
export function deleteKnowledge(id: number): Promise<void> {
  return apiRequestVoid({ method: 'DELETE', url: `/knowledge/${id}` })
}
