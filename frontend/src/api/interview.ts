import { apiRequest } from './http'
import type {
  CreateInterviewRecordRequest,
  InterviewRecord,
  InterviewSession,
  RequestOptions,
  StartInterviewRequest,
  SubmitAnswerRequest,
} from './types'

export function listInterviewSessions(options: RequestOptions = {}): Promise<InterviewSession[]> {
  return apiRequest({ method: 'GET', url: '/interviews/sessions', ...options })
}

export function getInterviewSession(
  id: number,
  options: RequestOptions = {},
): Promise<InterviewSession> {
  return apiRequest({ method: 'GET', url: `/interviews/sessions/${id}`, ...options })
}

export function startInterview(
  request: StartInterviewRequest,
  options: RequestOptions = {},
): Promise<InterviewSession> {
  return apiRequest({ method: 'POST', url: '/interviews/sessions', data: request, ...options })
}

export function submitInterviewAnswer(
  id: number,
  request: SubmitAnswerRequest,
  options: RequestOptions = {},
): Promise<InterviewSession> {
  return apiRequest({
    method: 'POST',
    url: `/interviews/sessions/${id}/answers`,
    data: request,
    ...options,
  })
}

export function finishInterview(
  id: number,
  options: RequestOptions = {},
): Promise<InterviewSession> {
  return apiRequest({ method: 'POST', url: `/interviews/sessions/${id}/finish`, ...options })
}

export function listInterviewRecords(options: RequestOptions = {}): Promise<InterviewRecord[]> {
  return apiRequest({ method: 'GET', url: '/interviews', ...options })
}

export function createInterviewRecord(
  request: CreateInterviewRecordRequest,
  options: RequestOptions = {},
): Promise<InterviewRecord> {
  return apiRequest({ method: 'POST', url: '/interviews', data: request, ...options })
}
