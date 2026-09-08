import { onBeforeUnmount, ref } from 'vue'
import { getErrorMessage } from '../api/errors'

const POLL_DELAY_MS = 1_600

interface ResumePollingOptions<T> {
  request: (signal: AbortSignal) => Promise<T>
  apply: (result: T) => void
  shouldPoll: () => boolean
  errorMessage: string
}

/** 请求结束后再安排下一轮；刷新和卸载都会取消旧请求并丢弃迟到的响应。 */
export function useResumePolling<T>(options: ResumePollingOptions<T>) {
  const loading = ref(false)
  const loadError = ref('')
  let timer: ReturnType<typeof setTimeout> | undefined
  let controller: AbortController | undefined
  let latestRequest = 0
  let disposed = false

  function cancel() {
    latestRequest++
    if (timer !== undefined) clearTimeout(timer)
    timer = undefined
    controller?.abort()
    controller = undefined
    loading.value = false
  }

  async function load(showLoading = true) {
    if (disposed) return
    cancel()
    const requestId = latestRequest
    const current = new AbortController()
    controller = current
    loading.value = showLoading
    loadError.value = ''

    try {
      const result = await options.request(current.signal)
      if (disposed || requestId !== latestRequest || current.signal.aborted) return
      options.apply(result)
    } catch (error: unknown) {
      if (disposed || requestId !== latestRequest || current.signal.aborted) return
      loadError.value = getErrorMessage(error, options.errorMessage)
    } finally {
      if (!disposed && requestId === latestRequest) {
        controller = undefined
        loading.value = false
        if (options.shouldPoll()) {
          timer = setTimeout(() => {
            timer = undefined
            void load(false)
          }, POLL_DELAY_MS)
        }
      }
    }
  }

  onBeforeUnmount(() => {
    disposed = true
    cancel()
  })

  return { loading, loadError, load, cancel }
}
