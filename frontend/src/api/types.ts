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

export interface RegisterRequest extends LoginRequest {
  email?: string
}

export interface AuthResult {
  token: string
  tokenType: 'Bearer' | string
  expiresIn: number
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

export type AgentRunStatus =
  'CREATED' | 'RUNNING' | 'WAITING_HUMAN' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'

export type AgentStepStatus =
  'PENDING' | 'RUNNING' | 'RETRY_WAIT' | 'WAITING_HUMAN' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'

export interface AgentStepDetail {
  id: number
  stepNo: number
  stepType: string
  status: AgentStepStatus
  inputSummary: string | null
  outputSummary: string | null
  outputArtifactId: number | null
  attemptCount: number
  latencyMs: number | null
  errorCode: string | null
  errorMessage: string | null
  startedAt: string | null
  finishedAt: string | null
}

export interface AgentRunDetail {
  id: number
  aiJobId: number
  resumeId: number
  status: AgentRunStatus
  checkpointStepNo: number
  totalSteps: number
  errorCode: string | null
  errorMessage: string | null
  steps: AgentStepDetail[]
}

export type HumanConfirmationDecision = 'CONFIRM' | 'REMOVE'
export type HumanConfirmationStatus = 'PENDING' | 'ANSWERED' | 'CANCELLED'

export interface HumanConfirmation {
  id: number
  runId: number
  stepId: number
  assessmentArtifactId: number
  claimId: string
  claimType: string
  claimIndex: number
  claimText: string
  claimTextSha256: string
  reasonCode: string
  question: string
  options: HumanConfirmationDecision[]
  status: HumanConfirmationStatus
  version: number
  decision: HumanConfirmationDecision | null
  answeredTime: string | null
  createTime: string
  updateTime: string
}

export interface HumanConfirmationList {
  runId: number
  runStatus: AgentRunStatus
  confirmations: HumanConfirmation[]
}

export interface HumanConfirmationAnswerRequest {
  confirmationVersion: number
  decision: HumanConfirmationDecision
}

export interface HumanConfirmationAnswerResult {
  confirmation: HumanConfirmation
  runStatus: AgentRunStatus
  runResumed: boolean
}

export interface AgentArtifact<T> {
  id: number
  runId: number
  producerStepId: number
  artifactType: string
  artifactVersion: number
  content: T
  contentHash: string
  createdAt: string
}

export type AgentPlanStatus = 'PENDING' | 'ACCEPTED' | 'REJECTED'
export type AgentToolCallStatus =
  'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'TIMED_OUT' | 'SUPERSEDED' | 'CANCELLED' | 'REJECTED'
export type AgentPlanFailurePolicy = 'RETRY_THEN_FAIL'

export interface AgentPlanNode {
  nodeId: string
  stepId: number | null
  stepNo: number
  stepType: string
  artifactType: string
  toolName: string
  toolVersion: string
  inputSchema: string
  outputSchema: string
  schemaVersion: string
  dependsOn: string[]
  timeoutMs: number
  maxAttempts: number
  modelCallCost: number
  failurePolicy: AgentPlanFailurePolicy
}

export interface AgentExecutionPlan {
  artifactId: number | null
  planHash: string | null
  plannerVersion: string
  policyVersion: string
  status: AgentPlanStatus
  rejectionCode: string | null
  nodes: AgentPlanNode[]
}

export interface AgentExecutionBudget {
  maxSteps: number
  maxToolCalls: number
  usedToolCalls: number
  maxModelCalls: number
  usedModelCalls: number
  runTimeoutMs: number
  stepTimeoutMs: number
  stepMaxAttempts: number
  deadlineAt: string
}

export interface AgentToolCallTrace {
  id: number
  stepId: number
  stepNo: number
  stepType: string
  planNodeId: string
  attemptNo: number
  callNo: number
  toolName: string
  toolVersion: string
  inputSchema: string
  outputSchema: string
  schemaVersion: string
  status: AgentToolCallStatus
  inputHash: string
  outputHash: string | null
  inputArtifactIds: number[]
  resultArtifactId: number | null
  modelCallCost: number
  resultSource: string | null
  latencyMs: number | null
  errorCode: string | null
  retryable: boolean
  startedAt: string
  deadlineAt: string
  finishedAt: string | null
}

export interface AgentExecutionTrace {
  runId: number
  workflowVersion: string
  traceRevision: number
  plan: AgentExecutionPlan
  budget: AgentExecutionBudget
  calls: AgentToolCallTrace[]
}

export interface ToolArtifactEnvelope<T> {
  toolName: string
  toolVersion: string
  schemaVersion: string
  inputSchema: string
  outputSchema: string
  inputArtifactIds: number[]
  inputHash: string
  resumeContentVersion: string | null
  jdContentVersion: string | null
  data: T
}

export interface JdRequirement {
  requirementId: string
  order: number
  category: string
  text: string
  priority: string
  sourceStart: number
  sourceEnd: number
  lineStart: number
  lineEnd: number
  normalizedTerms: string[]
}

export interface JdProfile {
  jdContentVersion: string
  sourceSha256: string
  requirements: JdRequirement[]
}

export interface ResumeEvidence {
  evidenceId: string
  evidenceType: string
  sectionName: string
  sourceText: string
  sourceTextSha256: string
  sourceStart: number
  sourceEnd: number
  lineStart: number
  lineEnd: number
  sourcePage: number | null
  normalizedTerms: string[]
  numbers: string[]
}

export interface EvidenceSet {
  resumeId: number
  resumeContentVersion: string
  sourceSha256: string
  evidence: ResumeEvidence[]
}

export type GapFindingStatus = 'MATCHED' | 'PARTIAL' | 'UNKNOWN'
export type GapFindingAction = 'NONE' | 'NEED_CONFIRMATION'

export interface GapFinding {
  requirementId: string
  requirementText: string
  status: GapFindingStatus
  action: GapFindingAction
  evidenceIds: string[]
  matchedTerms: string[]
  missingTerms: string[]
  reason: string
  confirmationQuestion: string | null
}

export interface GapReport {
  jdProfileArtifactId: number
  evidenceArtifactId: number
  jdContentVersion: string
  resumeContentVersion: string
  score: number
  totalRequirements: number
  matchedCount: number
  partialCount: number
  unknownCount: number
  findings: GapFinding[]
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
