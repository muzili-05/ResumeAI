export interface LocationSnapshot {
  pathname: string
  search: string
  hash: string
}

export interface UnauthorizedHandlerDependencies {
  clearSession(): void
  getLocation(): LocationSnapshot | undefined
  navigate(target: string): void
}

export function buildLoginRedirect(location: LocationSnapshot): string | undefined {
  if (location.pathname === '/login') {
    return undefined
  }
  const redirect = `${location.pathname}${location.search}${location.hash}`
  return `/login?redirect=${encodeURIComponent(redirect)}`
}

export function createUnauthorizedHandler(
  dependencies: UnauthorizedHandlerDependencies,
): () => void {
  let redirectStarted = false

  return () => {
    dependencies.clearSession()
    if (redirectStarted) {
      return
    }
    const location = dependencies.getLocation()
    if (!location) {
      return
    }
    const target = buildLoginRedirect(location)
    if (target) {
      redirectStarted = true
      dependencies.navigate(target)
    }
  }
}
