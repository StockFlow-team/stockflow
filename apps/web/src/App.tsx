import { useEffect, useState } from 'react'
import { createSession, type Session } from '@stockflow/api-client'
import type { LoginRequest } from './types/stockflow'
import { identity } from './services/stockflow'
import AuthForm from './app/AuthForm'
import Workspace from './app/Workspace'

export default function App() {
  const [session, setSession] = useState<Session | null>(null)
  const [expired, setExpired] = useState(false)

  useEffect(() => {
    if (!session) return
    document.addEventListener('visibilitychange', session.checkExpiry)
    return () => {
      document.removeEventListener('visibilitychange', session.checkExpiry)
      session.dispose()
    }
  }, [session])

  async function signIn(credentials: LoginRequest) {
    const login = await identity.login(credentials)
    const profile = await identity.getProfile(login.accessToken)
    const active = createSession(login, profile, () => {
      setSession(null)
      setExpired(true)
    }, window.stockFlowFetch)
    setExpired(false)
    setSession(active)
  }

  function signOut() {
    session?.dispose()
    setSession(null)
  }

  return session
    ? <Workspace session={session} onLogout={signOut} />
    : <AuthForm expired={expired} onLogin={signIn} />
}
