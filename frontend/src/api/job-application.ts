import { apiRequest } from './http'
import type {
  CreateJobApplicationRequest,
  JobApplication,
  JobApplicationStatus,
  PageResponse,
  RequestOptions,
} from './types'

/** 分页查询本人的投递，新的在前。 */
export function listJobApplications(
  query: { page: number; size: number },
  options: RequestOptions = {},
): Promise<PageResponse<JobApplication>> {
  return apiRequest({ method: 'GET', url: '/job-applications', params: query, ...options })
}

/** 新增一条投递。 */
export function createJobApplication(
  request: CreateJobApplicationRequest,
): Promise<JobApplication> {
  return apiRequest({ method: 'POST', url: '/job-applications', data: request })
}

/** 把投递推进到目标状态。 */
export function changeJobApplicationStatus(
  id: number,
  status: JobApplicationStatus,
): Promise<JobApplication> {
  return apiRequest({ method: 'PUT', url: `/job-applications/${id}/status`, data: { status } })
}
