const key = 'stockflow.accessToken'

function tabStorage() {
  // Electron uses a custom scheme. Capacitor serves HTTPS assets with a native bridge.
  if (!window.isSecureContext || !['http:', 'https:'].includes(window.location.protocol) ||
      'Capacitor' in window || 'stockFlowFetch' in window) return null
  return window.sessionStorage
}

export function readWebToken() {
  try {
    return tabStorage()?.getItem(key) ?? null
  } catch {
    return null
  }
}

export function saveWebToken(token: string | null) {
  try {
    const storage = tabStorage()
    if (token === null) storage?.removeItem(key)
    else storage?.setItem(key, token)
  } catch {
    // Browsers that block storage can still use the in-memory session.
  }
}
