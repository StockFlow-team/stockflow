import type { LoginResponse, Permission, Role, UserProfile } from '@stockflow/types'
import { ApiError } from './api.ts'
import { createStockFlowClient } from './stockflow.ts'

const read: Permission[] = [
  'catalog.read', 'inventory.read', 'expiration.read',
  'monitoring.read', 'alerts.read', 'notifications.read', 'replenishment.read',
]
const manage: Permission[] = [
  ...read, 'inventory.write', 'expiration.write',
  'monitoring.write', 'alerts.write', 'notifications.write', 'replenishment.write',
]
const permissions: Record<Role, Permission[]> = {
  VIEWER: read, MANAGER: manage, OWNER: [...manage, 'catalog.write'],
}

// /me authenticates the token. Claims only narrow UI permissions and session lifetime.
function sessionInfo(login: LoginResponse | string) {
  try {
    const token = typeof login === 'string' ? login : login.accessToken
    const parts = token.split('.')
    if (parts.length !== 3 || !parts.every(part => /^[A-Za-z0-9_-]+$/.test(part))) throw new Error()
    const claims = JSON.parse(atob(parts[1].replace(/-/g, '+').replace(/_/g, '/')))
    if (!Number.isSafeInteger(claims.exp) || typeof claims.sub !== 'string' || !claims.sub ||
        typeof claims.tenant_id !== 'string' || !claims.tenant_id || typeof claims.scope !== 'string') {
      throw new Error()
    }
    // Restoring a stored token must never start a new lifetime.
    let expiresAt = claims.exp * 1000
    if (typeof login !== 'string') {
      if (login.tokenType !== 'Bearer') throw new Error()
      expiresAt = Math.min(expiresAt, Date.now() + login.expiresIn * 1000)
    }
    if (!Number.isFinite(expiresAt) || expiresAt <= Date.now()) throw new Error()
    return { claims, expiresAt, token }
  } catch {
    throw new ApiError('Invalid or expired session. Sign in again.', 401)
  }
}

export function tokenExpiresAt(token: string) {
  return sessionInfo(token).expiresAt
}

export function createSession(
  login: LoginResponse | string,
  profile: UserProfile,
  onExpired: () => void,
  fetcher: typeof fetch = fetch,
) {
  const { claims, expiresAt, token } = sessionInfo(login)
  if (claims.tenant_id !== profile?.tenantId || claims.sub !== profile.userId ||
      !Object.hasOwn(permissions, profile.role)) {
    throw new ApiError('Invalid session profile.', 401)
  }
  const scopes = new Set(claims.scope.split(' '))
  const can = (permission: Permission) =>
    permissions[profile.role].includes(permission) && scopes.has(permission)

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

  return { token, profile, can, api, dispose, checkExpiry }
}

export type Session = ReturnType<typeof createSession>
