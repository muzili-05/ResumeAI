export const TOKEN_KEY = 'resumeai_token'
export const AUTH_CHANGED_EVENT = 'auth-changed'

export interface TokenStorage {
  getItem(key: string): string | null
  setItem(key: string, value: string): void
  removeItem(key: string): void
}

export interface SessionStore {
  getToken(): string | null
  setToken(token: string): void
  clearToken(): void
}

export function createSessionStore(storage: TokenStorage, notify = () => {}): SessionStore {
  return {
    getToken: () => storage.getItem(TOKEN_KEY),
    setToken: (token) => {
      const normalizedToken = token.trim()
      if (!normalizedToken) {
        throw new TypeError('token 不能为空')
      }
      storage.setItem(TOKEN_KEY, normalizedToken)
      notify()
    },
    clearToken: () => {
      if (storage.getItem(TOKEN_KEY) === null) {
        return
      }
      storage.removeItem(TOKEN_KEY)
      notify()
    },
  }
}

function getBrowserSession(): SessionStore | undefined {
  if (typeof window === 'undefined') {
    return undefined
  }
  return createSessionStore(window.localStorage, () => {
    window.dispatchEvent(new Event(AUTH_CHANGED_EVENT))
  })
}

export function getToken(): string | null {
  return getBrowserSession()?.getToken() ?? null
}

export function setToken(token: string): void {
  const session = getBrowserSession()
  if (!session) {
    throw new Error('浏览器存储不可用')
  }
  session.setToken(token)
}

export function clearToken(): void {
  getBrowserSession()?.clearToken()
}
