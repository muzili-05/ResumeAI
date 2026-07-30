import { apiRequest } from './http'
import type {
  AgentArtifact,
  AgentExecutionTrace,
  AgentRunDetail,
  HumanConfirmationAnswerRequest,
  HumanConfirmationAnswerResult,
  HumanConfirmationList,
  RequestOptions,
} from './types'

/**
 * 查询 Agent Run 及其步骤时间线。
 *
 * Agent Run 是长流程的事实来源；AI Job 只表示外层异步任务状态。
 */
export function getAgentRun(id: number, options: RequestOptions = {}): Promise<AgentRunDetail> {
  return apiRequest({ method: 'GET', url: `/agent-runs/${id}`, ...options })
}

/**
 * 幂等取消仍在执行的 Agent Run。
 */
export function cancelAgentRun(id: number, options: RequestOptions = {}): Promise<AgentRunDetail> {
  return apiRequest({ method: 'POST', url: `/agent-runs/${id}/cancel`, ...options })
}

/**
 * 读取经过后端归属与哈希校验的步骤产物。
 *
 * 泛型只提供编译期提示；调用方仍必须对网络返回的 content 做运行时契约校验。
 */
export function getAgentArtifact<T = unknown>(
  runId: number,
  artifactId: number,
  options: RequestOptions = {},
): Promise<AgentArtifact<T>> {
  return apiRequest({
    method: 'GET',
    url: `/agent-runs/${runId}/artifacts/${artifactId}`,
    ...options,
  })
}

/**
 * 读取当前用户 Agent Run 的安全执行轨迹投影。
 *
 * 后端不会通过该接口返回工具原始请求/响应；调用方仍必须校验计划、预算和调用之间的关系。
 */
export function getAgentExecutionTrace(
  runId: number,
  options: RequestOptions = {},
): Promise<AgentExecutionTrace> {
  return apiRequest({
    method: 'GET',
    url: `/agent-runs/${runId}/execution-trace`,
    ...options,
  })
}

/**
 * 查询当前用户可见的逐 Claim 人工确认项。
 *
 * Claim 文本和证据哈希由服务端冻结，浏览器只负责展示，不能自行构造确认内容。
 */
export function getHumanConfirmations(
  runId: number,
  options: RequestOptions = {},
): Promise<HumanConfirmationList> {
  return apiRequest({
    method: 'GET',
    url: `/agent-runs/${runId}/confirmations`,
    ...options,
  })
}

/**
 * 回答一个已存在的确认项。
 *
 * confirmationVersion 用于乐观锁；版本冲突后调用方应重新读取列表，而不是覆盖服务端状态。
 */
export function answerHumanConfirmation(
  runId: number,
  confirmationId: number,
  request: HumanConfirmationAnswerRequest,
  options: RequestOptions = {},
): Promise<HumanConfirmationAnswerResult> {
  return apiRequest({
    method: 'POST',
    url: `/agent-runs/${runId}/confirmations/${confirmationId}/answer`,
    data: request,
    ...options,
  })
}
