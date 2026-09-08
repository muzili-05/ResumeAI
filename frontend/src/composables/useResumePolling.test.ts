import { defineComponent, h, ref } from 'vue'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useResumePolling } from './useResumePolling'

interface Result {
  label: string
  processing: boolean
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (reason: Error) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

enableAutoUnmount(afterEach)

describe('useResumePolling', () => {
  beforeEach(() => vi.useFakeTimers())
  afterEach(() => vi.useRealTimers())

  function setup(request: (signal: AbortSignal) => Promise<Result>) {
    return mount(
      defineComponent({
        setup() {
          const result = ref<Result>()
          const { load, cancel, loading, loadError } = useResumePolling({
            request,
            apply: (value) => {
              result.value = value
            },
            shouldPoll: () => result.value?.processing === true,
            errorMessage: '加载失败，请重试',
          })
          return () =>
            h('div', [
              h('button', { class: 'refresh', onClick: () => void load() }, '刷新'),
              h('button', { class: 'cancel', onClick: cancel }, '取消'),
              h('span', { class: 'result' }, result.value?.label),
              h('span', { class: 'loading' }, String(loading.value)),
              h('span', { class: 'error' }, loadError.value),
            ])
        },
      }),
    )
  }

  it('请求完成后再轮询，终态停止轮询', async () => {
    const pending = deferred<Result>()
    const request = vi
      .fn()
      .mockResolvedValueOnce({ label: '处理中', processing: true })
      .mockReturnValueOnce(pending.promise)
    const wrapper = setup(request)
    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    await vi.advanceTimersByTimeAsync(1_600)
    expect(request).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(10_000)
    expect(request).toHaveBeenCalledTimes(2)

    pending.resolve({ label: '已完成', processing: false })
    await flushPromises()
    await vi.advanceTimersByTimeAsync(10_000)
    expect(wrapper.get('.result').text()).toBe('已完成')
    expect(request).toHaveBeenCalledTimes(2)
  })

  it.each(['resolve', 'reject'] as const)('刷新后忽略旧请求的迟到 %s', async (outcome) => {
    const old = deferred<Result>()
    const current = deferred<Result>()
    const request = vi.fn().mockReturnValueOnce(old.promise).mockReturnValueOnce(current.promise)
    const wrapper = setup(request)
    await wrapper.get('.refresh').trigger('click')
    const oldSignal = request.mock.calls[0]![0] as AbortSignal
    await wrapper.get('.refresh').trigger('click')
    expect(oldSignal.aborted).toBe(true)

    if (outcome === 'resolve') old.resolve({ label: '旧数据', processing: true })
    else old.reject(new Error('旧请求失败'))
    await flushPromises()
    expect(wrapper.get('.result').text()).toBe('')
    expect(wrapper.get('.error').text()).toBe('')
    expect(wrapper.get('.loading').text()).toBe('true')

    current.resolve({ label: '新数据', processing: false })
    await flushPromises()
    expect(wrapper.get('.result').text()).toBe('新数据')
    expect(wrapper.get('.loading').text()).toBe('false')
    expect(vi.getTimerCount()).toBe(0)
  })

  it('卸载时取消在途请求，迟到响应不再启动轮询', async () => {
    const pending = deferred<Result>()
    const request = vi.fn().mockReturnValue(pending.promise)
    const wrapper = setup(request)
    await wrapper.get('.refresh').trigger('click')
    const signal = request.mock.calls[0]![0] as AbortSignal
    wrapper.unmount()

    expect(signal.aborted).toBe(true)
    pending.resolve({ label: '迟到数据', processing: true })
    await flushPromises()
    await vi.advanceTimersByTimeAsync(10_000)
    expect(request).toHaveBeenCalledTimes(1)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('主动取消会清除已安排的轮询', async () => {
    const request = vi.fn().mockResolvedValue({ label: '处理中', processing: true })
    const wrapper = setup(request)
    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    await wrapper.get('.cancel').trigger('click')
    await vi.advanceTimersByTimeAsync(10_000)

    expect(request).toHaveBeenCalledTimes(1)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('失败结束加载，刷新成功清除错误', async () => {
    const request = vi
      .fn()
      .mockRejectedValueOnce(new Error('网络中断'))
      .mockResolvedValueOnce({ label: '恢复成功', processing: false })
    const wrapper = setup(request)
    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    expect(wrapper.get('.error').text()).not.toBe('')
    expect(wrapper.get('.loading').text()).toBe('false')

    await wrapper.get('.refresh').trigger('click')
    await flushPromises()
    expect(wrapper.get('.result').text()).toBe('恢复成功')
    expect(wrapper.get('.error').text()).toBe('')
  })
})
