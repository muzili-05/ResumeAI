import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  answerHumanConfirmation,
  cancelAgentRun,
  getAgentArtifact,
  getAgentExecutionTrace,
  getAgentRun,
  getHumanConfirmations,
} from './agent'
import { apiRequest } from './http'

vi.mock('./http', () => ({ apiRequest: vi.fn() }))

const requestMock = vi.mocked(apiRequest)

describe('agent API', () => {
  beforeEach(() => requestMock.mockReset())

  it('查询 Agent Run 时透传取消信号', async () => {
    const controller = new AbortController()
    requestMock.mockResolvedValue({ id: 201 })

    await getAgentRun(201, { signal: controller.signal })

    expect(requestMock).toHaveBeenCalledWith({
      method: 'GET',
      url: '/agent-runs/201',
      signal: controller.signal,
    })
  })

  it('调用幂等取消接口', async () => {
    requestMock.mockResolvedValue({ id: 201, status: 'CANCELLED' })

    await cancelAgentRun(201)

    expect(requestMock).toHaveBeenCalledWith({
      method: 'POST',
      url: '/agent-runs/201/cancel',
    })
  })

  it('按 Run 和 Artifact 编号读取产物并透传取消信号', async () => {
    const controller = new AbortController()
    requestMock.mockResolvedValue({ id: 501, runId: 201 })

    await getAgentArtifact(201, 501, { signal: controller.signal })

    expect(requestMock).toHaveBeenCalledWith({
      method: 'GET',
      url: '/agent-runs/201/artifacts/501',
      signal: controller.signal,
    })
  })

  it('读取安全执行轨迹并透传取消信号', async () => {
    const controller = new AbortController()
    requestMock.mockResolvedValue({ runId: 201, traceRevision: 4 })

    await getAgentExecutionTrace(201, { signal: controller.signal })

    expect(requestMock).toHaveBeenCalledWith({
      method: 'GET',
      url: '/agent-runs/201/execution-trace',
      signal: controller.signal,
    })
  })

  it('读取当前 Run 的逐 Claim 人工确认项', async () => {
    const controller = new AbortController()
    requestMock.mockResolvedValue({ runId: 201, runStatus: 'WAITING_HUMAN', confirmations: [] })

    await getHumanConfirmations(201, { signal: controller.signal })

    expect(requestMock).toHaveBeenCalledWith({
      method: 'GET',
      url: '/agent-runs/201/confirmations',
      signal: controller.signal,
    })
  })

  it('只提交服务端确认项编号、版本和决策', async () => {
    const controller = new AbortController()
    requestMock.mockResolvedValue({ runStatus: 'WAITING_HUMAN', runResumed: false })

    await answerHumanConfirmation(
      201,
      41,
      { confirmationVersion: 3, decision: 'REMOVE' },
      { signal: controller.signal },
    )

    expect(requestMock).toHaveBeenCalledWith({
      method: 'POST',
      url: '/agent-runs/201/confirmations/41/answer',
      data: { confirmationVersion: 3, decision: 'REMOVE' },
      signal: controller.signal,
    })
  })
})
