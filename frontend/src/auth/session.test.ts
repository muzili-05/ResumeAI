import { describe, expect, it, vi } from 'vitest'
import { createSessionStore, TOKEN_KEY, type TokenStorage } from './session'

class MemoryStorage implements TokenStorage {
  private readonly values = new Map<string, string>()

  getItem(key: string): string | null {
    return this.values.get(key) ?? null
  }

  setItem(key: string, value: string): void {
    this.values.set(key, value)
  }

  removeItem(key: string): void {
    this.values.delete(key)
  }
}

describe('session store', () => {
  it('stores a normalized token and notifies listeners', () => {
    const storage = new MemoryStorage()
    const notify = vi.fn()
    const session = createSessionStore(storage, notify)

    session.setToken('  signed-token  ')

    expect(storage.getItem(TOKEN_KEY)).toBe('signed-token')
    expect(session.getToken()).toBe('signed-token')
    expect(notify).toHaveBeenCalledOnce()
  })

  it('rejects a blank token', () => {
    const session = createSessionStore(new MemoryStorage())

    expect(() => session.setToken('   ')).toThrow(TypeError)
  })

  it('only notifies when an existing token is removed', () => {
    const notify = vi.fn()
    const session = createSessionStore(new MemoryStorage(), notify)

    session.clearToken()
    session.setToken('token')
    session.clearToken()
    session.clearToken()

    expect(session.getToken()).toBeNull()
    expect(notify).toHaveBeenCalledTimes(2)
  })
})
