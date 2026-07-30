import { describe, expect, it, vi } from 'vitest'
import { buildValidAgentExecutionTrace } from '../test/agentExecutionTraceFixtures'
import { useAgentExecutionTrace } from './useAgentExecutionTrace'

interface Deferred<T> {
  promise: Promise<T>
  resolve: (value: T) => void
  reject: (reason: unknown) => void
}

function deferred<T>(): Deferred<T> {
  let resolve!: (value: T) => void
  let reject!: (reason: unknown) => void
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise
    reject = rejectPromise
  })
  return { promise, resolve, reject }
}

describe('useAgentExecutionTrace', () => {
  it('加载并校验当前 Run 的执行轨迹', async () => {
    let currentRunId: number | null = 201
    const fetcher = vi.fn().mockResolvedValue(buildValidAgentExecutionTrace(201, 6))
    const controller = useAgentExecutionTrace(() => currentRunId, fetcher)

    await controller.sync(201)

    expect(fetcher).toHaveBeenCalledWith(
      201,
      expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    expect(controller.trace.value).toMatchObject({ runId: 201, traceRevision: 6 })
    expect(controller.loading.value).toBe(false)
    expect(controller.error.value).toBe('')
    currentRunId = null
  })

  it('契约校验失败时清空旧轨迹并使用固定安全错误', async () => {
    const responses = [
      buildValidAgentExecutionTrace(201, 6),
      { ...buildValidAgentExecutionTrace(201, 7), rawResponse: 'private resume' },
    ]
    const fetcher = vi.fn().mockImplementation(() => Promise.resolve(responses.shift()))
    const controller = useAgentExecutionTrace(() => 201, fetcher)
    await controller.sync(201)
    await controller.sync(201, true)

    expect(controller.trace.value).toBeNull()
    expect(controller.error.value).toContain('已停止展示不可信的计划和工具调用')
    expect(controller.error.value).not.toContain('private resume')
  })

  it('切换 Run 时中止旧请求，迟到响应不能覆盖新 Run', async () => {
    let currentRunId: number | null = 201
    const first = deferred<unknown>()
    const second = deferred<unknown>()
    const signals: AbortSignal[] = []
    const fetcher = vi
      .fn()
      .mockImplementation((_runId: number, options: { signal: AbortSignal }) => {
        signals.push(options.signal)
        return signals.length === 1 ? first.promise : second.promise
      })
    const controller = useAgentExecutionTrace(() => currentRunId, fetcher)

    const firstRequest = controller.sync(201)
    currentRunId = 202
    const secondRequest = controller.sync(202)
    expect(signals[0].aborted).toBe(true)

    second.resolve(buildValidAgentExecutionTrace(202, 2))
    await secondRequest
    first.resolve(buildValidAgentExecutionTrace(201, 99))
    await firstRequest

    expect(controller.trace.value).toMatchObject({ runId: 202, traceRevision: 2 })
    expect(controller.loading.value).toBe(false)
  })

  it('同一 Run 的旧 revision 不能覆盖已经展示的新 revision', async () => {
    const fetcher = vi
      .fn()
      .mockResolvedValueOnce(buildValidAgentExecutionTrace(201, 8))
      .mockResolvedValueOnce(buildValidAgentExecutionTrace(201, 7))
    const controller = useAgentExecutionTrace(() => 201, fetcher)

    await controller.sync(201)
    await controller.sync(201, true)

    expect(controller.trace.value?.traceRevision).toBe(8)
    expect(controller.error.value).toBe('')
  })

  it('同一 Run 的并发普通同步复用请求，强制刷新会中止旧请求', async () => {
    const first = deferred<unknown>()
    const second = deferred<unknown>()
    const signals: AbortSignal[] = []
    const fetcher = vi
      .fn()
      .mockImplementation((_runId: number, options: { signal: AbortSignal }) => {
        signals.push(options.signal)
        return signals.length === 1 ? first.promise : second.promise
      })
    const controller = useAgentExecutionTrace(() => 201, fetcher)

    const request = controller.sync(201)
    const coalesced = controller.sync(201)
    expect(fetcher).toHaveBeenCalledTimes(1)

    const forced = controller.sync(201, true)
    expect(fetcher).toHaveBeenCalledTimes(2)
    expect(signals[0].aborted).toBe(true)

    second.resolve(buildValidAgentExecutionTrace(201, 2))
    await forced
    first.resolve(buildValidAgentExecutionTrace(201, 1))
    await Promise.all([request, coalesced])
    expect(controller.trace.value?.traceRevision).toBe(2)
  })

  it('reset/dispose 中止请求并清空全部可见状态', async () => {
    const pending = deferred<unknown>()
    let signal: AbortSignal | undefined
    const fetcher = vi
      .fn()
      .mockImplementation((_runId: number, options: { signal: AbortSignal }) => {
        signal = options.signal
        return pending.promise
      })
    const controller = useAgentExecutionTrace(() => 201, fetcher)

    const request = controller.sync(201)
    expect(controller.loading.value).toBe(true)
    controller.dispose()
    expect(signal?.aborted).toBe(true)
    expect(controller.trace.value).toBeNull()
    expect(controller.loading.value).toBe(false)
    expect(controller.error.value).toBe('')

    pending.resolve(buildValidAgentExecutionTrace())
    await request
    expect(controller.trace.value).toBeNull()
  })
})
