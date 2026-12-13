
import { useState } from 'react'
import type { FormEvent } from 'react'

import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  CircularProgress,
  Container,
  Stack,
  TextField,
  Typography,
} from '@mui/material'

import Inventory2OutlinedIcon from '@mui/icons-material/Inventory2Outlined'

import Workspace from './app/Workspace'
import { loadWorkspace } from './services/stockflow'
import type { WorkspaceData } from './types/stockflow'

interface Session {
  token: string
  data: WorkspaceData
}

export default function App() {
  const [token, setToken] = useState('')
  const [session, setSession] = useState<Session | null>(null)

  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')

  async function signIn(event: FormEvent) {
    event.preventDefault()

    if (loading) return

    const accessToken = token.trim()

    if (!accessToken) {
      setError('An access token is required.')
      return
    }

    setLoading(true)
    setError('')

    try {
      const data = await loadWorkspace(accessToken)

      setSession({
        token: accessToken,
        data,
      })
    } catch (exception) {
      setError(
        exception instanceof Error
          ? exception.message
          : 'Unable to access StockFlow.',
      )
    } finally {
      setToken('')
      setLoading(false)
    }
  }

  function signOut() {
    setSession(null)
    setToken('')
    setError('')
  }

  if (session) {
    return (
      <Workspace
        token={session.token}
        initialData={session.data}
        onLogout={signOut}
      />
    )
  }

  return (
    <Box
      sx={{
        minHeight: '100vh',
        display: 'flex',
        alignItems: 'center',
        py: 4,
      }}
    >
      <Container maxWidth="xs">
        <Stack spacing={3}>
          <Stack spacing={1} sx={{ alignItems: 'center' }}>
            <Inventory2OutlinedIcon
              color="primary"
              sx={{ fontSize: 64 }}
            />

            <Typography variant="h4">
              StockFlow
            </Typography>

            <Typography
              color="text.secondary"
              sx={{ textAlign: 'center' }}
            >
              Inventory Management Platform
            </Typography>
          </Stack>

          <Card>
            <CardContent>
              <Box component="form" onSubmit={signIn}>
                <Stack spacing={3}>
                  <Typography variant="h6">
                    Welcome to StockFlow
                  </Typography>

                  <Typography variant="body2" color="text.secondary">
                    Enter the access key provided by your administrator.
                  </Typography>

                  {error && (
                    <Alert severity="error">
                      {error}
                    </Alert>
                  )}

                  <TextField
                    label="Access Key"
                    type="password"
                    slotProps={{ htmlInput: { autoCapitalize: 'none', spellCheck: false } }}
                    value={token}
                    autoComplete="off"
                    required
                    disabled={loading}
                    onChange={(event) =>
                      setToken(event.target.value)
                    }
                  />

                  <Button
                    type="submit"
                    variant="contained"
                    disabled={!token.trim() || loading}
                    size="large"
                  >
                    {loading ? (
                      <CircularProgress
                        color="inherit"
                        size={22}
                      />
                    ) : (
                      'Sign in'
                    )}
                  </Button>
                </Stack>
              </Box>
            </CardContent>
          </Card>

          <Typography
            color="text.secondary"
            variant="caption"
            sx={{ textAlign: 'center' }}
          >
            StockFlow — Inventory Management
          </Typography>
        </Stack>
      </Container>
    </Box>
  )
}
