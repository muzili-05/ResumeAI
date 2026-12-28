export type ApiResponse<T> =
  | {
      success: true
      data: T
      code: string
      message: string
    }
  | {
      success: false
      data: null
      code: string
      message: string
    }

export interface PageResponse<T> {
  items: T[]
  total: number
  totalPages: number
  page: number
  size: number
}

export interface RequestOptions {
  signal?: AbortSignal
}

export interface LoginRequest {
  username: string
  password: string
}

export interface PublicKeyResult {
  publicKey: string
}

export interface RegisterRequest extends LoginRequest {
  email?: string
}

export interface AuthResult {
  token: string
  tokenType: 'Bearer' | string
  expiresIn: number
}

// 对应后端 UserProfileResponse；nickname 字段一定存在，没设置过时值为 null
export interface UserProfile {
  username: string
  nickname: string | null
  email: string | null
  createdAt: string
}

export interface UpdateNicknameRequest {
  nickname: string
}

export type ResumeStatus = 'PROCESSING' | 'PARSED' | 'FAILED'

export interface ResumeDetail {
  id: number
  originalFilename: string
  storedFilename: string
  extractedText: string | null
  parsedProfile: string | null
  status: ResumeStatus
  errorMessage: string | null
  createdAt: string
  updatedAt: string
}

export interface ResumeProfile {
  professionalSummary: string
  skills: string[]
  experiences: string[]
  education: string[]
  highlights: string[]
  source: string
}

export interface ResumeOptimization {
  score: number
  matchedSkills: string[]
  missingSkills: string[]
  optimizedSummary: string
  rewrittenHighlights: string[]
  suggestions: string[]
  source: string
  requirementAnalyses?: RequirementAnalysis[]
  evidence?: EvidenceReference[]
}

export type RequirementPriority = 'MUST' | 'IMPORTANT' | 'BONUS'
export type RequirementMatchStatus = 'MATCHED' | 'PARTIAL' | 'UNKNOWN'

export interface RequirementCriterion {
  criterionId: string
  criterionText: string
  status: RequirementMatchStatus
  evidenceIds: string[]
  closestSourceText: string
  matchedTerms: string[]
  missingTerms: string[]
  reason: string
}

export interface RequirementAnalysis {
  requirementId: string
  requirementText: string
  priority: RequirementPriority
  status: RequirementMatchStatus
  declaredLevel: string
  reason: string
  criteria: RequirementCriterion[]
}

export interface EvidenceReference {
  evidenceId: string
  sectionName: string
  sourceText: string
  sourceStart: number
  sourceEnd: number
}

export interface ResumeListQuery {
  page?: number
  size?: number
  status?: ResumeStatus
  keyword?: string
}

export interface AnalyzeResumeRequest {
  jobDescription: string
}

export type AiJobStatus =
  'PENDING' | 'RUNNING' | 'WAITING_HUMAN' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'

export interface AiJob {
  id: number
  jobType: string
  resumeId: number
  agentRunId: number | null
  status: AiJobStatus
  result: ResumeOptimization | null
  resultSource: string | null
  errorCode: string | null
  errorMessage: string | null
  retryCount: number
  latencyMs: number | null
  createdAt: string
  updatedAt: string
}

/** 分析记录列表中的一条摘要。 */
export interface AiJobSummary {
  id: number
  status: AiJobStatus
  score: number | null
  jobTitle: string
  resultSource: string | null
  createdAt: string
}

export interface InterviewTurn {
  id: number
  turnNo: number
  question: string
  answer: string
  score: number
  feedback: string
  strengths: string[]
  improvements: string[]
  evaluationSource: string
  createTime: string
}

export interface InterviewSession {
  id: number
  resumeId: number
  jobDescription: string
  status: string
  currentQuestion: string | null
  overallScore: number | null
  summary: string | null
  startedAt: string
  finishedAt: string | null
  turns: InterviewTurn[]
}

export interface StartInterviewRequest {
  resumeId: number
  jobDescription: string
}

export interface SubmitAnswerRequest {
  answer: string
}

export type JobApplicationStatus = 'APPLIED' | 'INTERVIEW' | 'FINISHED'

export interface JobApplication {
  id: number
  company: string
  jobTitle: string
  appliedTime: string
  status: JobApplicationStatus
  updateTime: string
}

export interface CreateJobApplicationRequest {
  company: string
  jobTitle: string
  appliedTime: string
}

export type KnowledgeStatus = 'PROCESSING' | 'READY' | 'FAILED' | 'DELETING' | 'DELETE_FAILED'

export interface KnowledgeDocument {
  id: number
  filename: string
  fileSize: number
  status: KnowledgeStatus
  chunkCount: number
  errorMessage: string | null
  createTime: string
}
