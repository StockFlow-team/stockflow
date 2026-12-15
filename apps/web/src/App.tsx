import { useEffect, useState } from 'react'
import { Alert, Button, CircularProgress, Container, Stack, Typography } from '@mui/material'
import { ApiError, createSession, tokenExpiresAt, type Session } from '@stockflow/api-client'
import type { LoginRequest } from './types/stockflow'
import { identity } from './services/stockflow'
import { readWebToken, saveWebToken } from './services/webSession'
import AuthForm from './app/AuthForm'
import Workspace from './app/Workspace'

type AuthState =
  | { status: 'signedOut', expired?: boolean }
  | { status: 'restoring', token: string, error?: string }
  | { status: 'active', session: Session }

function initialState(): AuthState {
  const token = readWebToken()
  return token === null ? { status: 'signedOut' } : { status: 'restoring', token }
}

export default function App() {
  const [state, setState] = useState<AuthState>(initialState)

  function expire() {
    saveWebToken(null)
    setState({ status: 'signedOut', expired: true })
  }

  useEffect(() => {
    if (state.status === 'active') {
      const { session } = state
      document.addEventListener('visibilitychange', session.checkExpiry)
      return () => {
        document.removeEventListener('visibilitychange', session.checkExpiry)
        session.dispose()
      }
    }
    if (state.status !== 'restoring') return

    const { token, error } = state
    const controller = new AbortController()
    const { signal } = controller
    let expiry: number
    let timeout: number

    async function restore() {
      if (signal.aborted) return
      try {
        expiry = window.setTimeout(expire, tokenExpiresAt(token) - Date.now())
        if (error) return // Keep the expiration timer running while waiting for retry.
        timeout = window.setTimeout(() => controller.abort('timeout'), 15000)
        const profile = await identity.getProfile(token, signal)
        if (signal.aborted) return
        const session = createSession(token, profile, expire)
        setState({ status: 'active', session })
      } catch (failure) {
        if (signal.aborted && signal.reason !== 'timeout') return
        if (failure instanceof ApiError && failure.status === 401) {
          expire()
          return
        }
        setState({
          status: 'restoring', token,
          error: failure instanceof ApiError && failure.status === 403
            ? 'No tienes permiso para consultar tu perfil. Tu sesión se conserva.'
            : 'No se pudo verificar tu sesión. Revisa la conexión y vuelve a intentarlo.',
        })
      }
    }

    queueMicrotask(restore)
    return () => {
      controller.abort()
      window.clearTimeout(expiry)
      window.clearTimeout(timeout)
    }
  }, [state])

  async function signIn(credentials: LoginRequest) {
    const login = await identity.login(credentials)
    const profile = await identity.getProfile(login.accessToken)
    const session = createSession(login, profile, expire, window.stockFlowFetch)
    saveWebToken(session.token)
    setState({ status: 'active', session })
  }

  function signOut() {
    if (state.status === 'active') state.session.dispose()
    saveWebToken(null)
    setState({ status: 'signedOut' })
  }

  if (state.status === 'restoring') {
    return (
      <Container component="main" maxWidth="xs" sx={{ display: 'grid', minHeight: '100dvh', alignItems: 'center' }}>
        {state.error ? (
          <Stack spacing={2}>
            <Alert severity="warning">{state.error}</Alert>
            <Button variant="contained" onClick={() => setState({ status: 'restoring', token: state.token })}>
              Reintentar
            </Button>
            <Button onClick={signOut}>Cerrar sesión</Button>
          </Stack>
        ) : (
          <Stack role="status" spacing={2} sx={{ alignItems: 'center' }}>
            <CircularProgress aria-label="Verificando sesión" />
            <Typography>Verificando tu sesión…</Typography>
          </Stack>
        )}
      </Container>
    )
  }

  return state.status === 'active'
    ? <Workspace session={state.session} onLogout={signOut} />
    : <AuthForm expired={state.expired ?? false} onLogin={signIn} />
}
