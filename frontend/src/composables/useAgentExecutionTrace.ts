import { ref } from 'vue'
import { getAgentExecutionTrace } from '../api/agent'
import { getErrorMessage } from '../api/errors'
import type { AgentExecutionTrace } from '../api/types'
import {
  AgentExecutionTraceContractError,
  parseAgentExecutionTrace,
} from '../utils/agentExecutionTrace'

type ExecutionTraceFetcher = (runId: number, options: { signal: AbortSignal }) => Promise<unknown>

export interface AgentExecutionTraceController {
  trace: ReturnType<typeof ref<AgentExecutionTrace | null>>
  loading: ReturnType<typeof ref<boolean>>
  error: ReturnType<typeof ref<string>>
  sync: (runId: number, force?: boolean) => Promise<void>
  reset: () => void
  dispose: () => void
}

/**
 * 管理持续变化的 A3 执行轨迹。
 *
 * 请求序号阻止迟到响应回写，currentRunId 阻止跨 Run 拼接，traceRevision 阻止旧快照覆盖
 * 已展示的新快照。该请求控制器与 AI Job 轮询、A2 Artifact 加载相互独立。
 */
export function useAgentExecutionTrace(
  currentRunId: () => number | null,
  fetchTrace: ExecutionTraceFetcher = getAgentExecutionTrace,
): AgentExecutionTraceController {
  const trace = ref<AgentExecutionTrace | null>(null)
  const loading = ref(false)
  const error = ref('')

  let activeController: AbortController | undefined
  let activeRunId: number | null = null
  let activeRequest: Promise<void> | undefined
  let latestRequestId = 0

  async function sync(runId: number, force = false): Promise<void> {
    if (!Number.isSafeInteger(runId) || runId <= 0 || currentRunId() !== runId) return
    if (!force && activeRunId === runId && activeRequest) {
      await activeRequest
      return
    }

    activeController?.abort()
    const controller = new AbortController()
    const requestId = ++latestRequestId
    activeController = controller
    activeRunId = runId
    loading.value = true
    error.value = ''

    const request = load(runId, requestId, controller)
    activeRequest = request
    await request
  }

  async function load(runId: number, requestId: number, controller: AbortController) {
    try {
      const response = await fetchTrace(runId, { signal: controller.signal })
      if (controller.signal.aborted || requestId !== latestRequestId || currentRunId() !== runId) {
        return
      }

      const parsed = parseAgentExecutionTrace(response)
      if (parsed.runId !== runId) {
        throw new AgentExecutionTraceContractError('执行轨迹不属于当前 Agent Run')
      }
      const current = trace.value
      if (current?.runId === runId && parsed.traceRevision < current.traceRevision) {
        return
      }
      if (current?.runId === runId && parsed.traceRevision === current.traceRevision) {
        error.value = ''
        return
      }
      trace.value = parsed
      error.value = ''
    } catch (caught: unknown) {
      if (controller.signal.aborted || requestId !== latestRequestId || currentRunId() !== runId) {
        return
      }
      trace.value = null
      error.value =
        caught instanceof AgentExecutionTraceContractError
          ? '执行轨迹校验失败，已停止展示不可信的计划和工具调用。'
          : getErrorMessage(caught, '执行轨迹加载失败，请稍后重试。')
    } finally {
      if (requestId === latestRequestId) {
        if (activeController === controller) activeController = undefined
        activeRunId = null
        activeRequest = undefined
        loading.value = false
      }
    }
  }

  function reset() {
    latestRequestId += 1
    activeController?.abort()
    activeController = undefined
    activeRunId = null
    activeRequest = undefined
    trace.value = null
    loading.value = false
    error.value = ''
  }

  return {
    trace,
    loading,
    error,
    sync,
    reset,
    dispose: reset,
  }
}
