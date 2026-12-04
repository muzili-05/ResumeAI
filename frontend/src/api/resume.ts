import { apiRequest, apiRequestVoid } from './http'
import type {
  AnalyzeResumeRequest,
  AiJob,
  AiJobSummary,
  PageResponse,
  RequestOptions,
  ResumeDetail,
  ResumeListQuery,
  ResumeOptimization,
} from './types'

export function listResumes(
  query: ResumeListQuery = {},
  options: RequestOptions = {},
): Promise<PageResponse<ResumeDetail>> {
  return apiRequest({ method: 'GET', url: '/resumes', params: query, ...options })
}

export function getResume(id: number, options: RequestOptions = {}): Promise<ResumeDetail> {
  return apiRequest({ method: 'GET', url: `/resumes/${id}`, ...options })
}

export function uploadResume(file: File, options: RequestOptions = {}): Promise<ResumeDetail> {
  const formData = new FormData()
  formData.append('file', file)
  return apiRequest({ method: 'POST', url: '/resumes/upload', data: formData, ...options })
}

export function deleteResume(id: number, options: RequestOptions = {}): Promise<void> {
  return apiRequestVoid({ method: 'DELETE', url: `/resumes/${id}`, ...options })
}

export function optimizeResume(
  id: number,
  request: AnalyzeResumeRequest,
  options: RequestOptions = {},
): Promise<ResumeOptimization> {
  return apiRequest({ method: 'POST', url: `/resumes/${id}/optimize`, data: request, ...options })
}

export function createResumeOptimizationJob(
  id: number,
  request: AnalyzeResumeRequest,
  options: RequestOptions = {},
): Promise<AiJob> {
  return apiRequest({
    method: 'POST',
    url: `/ai-jobs/resume-optimization/${id}`,
    data: request,
    ...options,
  })
}

export function getAiJob(id: number, options: RequestOptions = {}): Promise<AiJob> {
  return apiRequest({ method: 'GET', url: `/ai-jobs/${id}`, ...options })
}

/** 列出某份简历最近的分析记录，新的在前。 */
export function listAiJobs(resumeId: number, options: RequestOptions = {}): Promise<AiJobSummary[]> {
  return apiRequest({ method: 'GET', url: '/ai-jobs', params: { resumeId }, ...options })
}

export function retryAiJob(id: number, options: RequestOptions = {}): Promise<AiJob> {
  return apiRequest({ method: 'POST', url: `/ai-jobs/${id}/retry`, ...options })
}

export function reparseResume(id: number, options: RequestOptions = {}): Promise<ResumeDetail> {
  return apiRequest({ method: 'POST', url: `/resumes/${id}/reparse`, ...options })
}
