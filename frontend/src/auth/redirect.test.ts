import { describe, expect, it, vi } from 'vitest'
import { buildLoginRedirect, createUnauthorizedHandler } from './redirect'

describe('unauthorized redirect', () => {
  it('keeps the complete local route in the redirect query', () => {
    const target = buildLoginRedirect({
      pathname: '/resumes',
      search: '?page=3&keyword=java',
      hash: '#latest',
    })

    expect(target).toBe('/login?redirect=%2Fresumes%3Fpage%3D3%26keyword%3Djava%23latest')
  })

  it('does not redirect again when concurrent requests all return 401', () => {
    const clearSession = vi.fn()
    const navigate = vi.fn()
    const handleUnauthorized = createUnauthorizedHandler({
      clearSession,
      getLocation: () => ({ pathname: '/interviews', search: '', hash: '' }),
      navigate,
    })

    handleUnauthorized()
    handleUnauthorized()

    expect(clearSession).toHaveBeenCalledTimes(2)
    expect(navigate).toHaveBeenCalledOnce()
    expect(navigate).toHaveBeenCalledWith('/login?redirect=%2Finterviews')
  })

  it('does not create a login-to-login redirect loop', () => {
    expect(buildLoginRedirect({ pathname: '/login', search: '', hash: '' })).toBeUndefined()
  })
})
