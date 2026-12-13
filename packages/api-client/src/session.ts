import type { LoginResponse, Permission, Role, UserProfile } from '@stockflow/types'
import { ApiError } from './api.ts'
import { createStockFlowClient } from './stockflow.ts'

const read: Permission[] = ['catalog.read', 'inventory.read', 'expiration.read']
const manage: Permission[] = [...read, 'inventory.write', 'expiration.write']
const permissions: Record<Role, Permission[]> = {
  VIEWER: read, MANAGER: manage, OWNER: [...manage, 'catalog.write'],
}

// /me authenticates the token. Claims only narrow UI permissions and session lifetime.
function sessionInfo(login: LoginResponse, profile: UserProfile) {
  try {
    const payload = login.accessToken.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const claims = JSON.parse(atob(payload))
    const expiresAt = Math.min(claims.exp * 1000, Date.now() + login.expiresIn * 1000)
    if (login.tokenType !== 'Bearer' || !Number.isFinite(expiresAt) || expiresAt <= Date.now() ||
        claims.tenant_id !== profile.tenantId || claims.sub !== profile.userId ||
        typeof claims.scope !== 'string' || !Object.hasOwn(permissions, profile.role)) {
      throw new Error()
    }
    const scopes = new Set(claims.scope.split(' '))
    const can = (permission: Permission) =>
      permissions[profile.role].includes(permission) && scopes.has(permission)
    return { expiresAt, can }
  } catch {
    throw new ApiError('Invalid or expired session. Sign in again.', 401)
  }
}

export function createSession(
  login: LoginResponse,
  profile: UserProfile,
  onExpired: () => void,
  fetcher: typeof fetch = fetch,
) {
  const { expiresAt, can } = sessionInfo(login, profile)
  const controller = new AbortController()
  const { signal } = controller

  function dispose() {
    clearTimeout(timer)
    controller.abort()
  }

  function expire() {
    if (signal.aborted) return
    dispose()
    onExpired()
  }

  const timer = setTimeout(expire, expiresAt - Date.now())
  function checkExpiry() {
    if (Date.now() >= expiresAt) expire()
  }

  const api = createStockFlowClient('', async (input, init) => {
    checkExpiry()
    signal.throwIfAborted()
    const response = await fetcher(input, { ...init, signal })
    // Native transports can finish after sign-out even if fetch was aborted.
    signal.throwIfAborted()
    if (response.status === 401) expire()
    return response
  })

  return { token: login.accessToken, profile, can, api, dispose, checkExpiry }
}

export type Session = ReturnType<typeof createSession>
