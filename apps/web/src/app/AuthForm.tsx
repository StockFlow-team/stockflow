import { useEffect, useRef, useState, type FormEvent } from 'react'
import {
  Alert, Box, Button, Card, CircularProgress, Container, IconButton,
  InputAdornment, Stack, TextField, Typography,
} from '@mui/material'
import Inventory2OutlinedIcon from '@mui/icons-material/Inventory2Outlined'
import VisibilityOutlinedIcon from '@mui/icons-material/VisibilityOutlined'
import VisibilityOffOutlinedIcon from '@mui/icons-material/VisibilityOffOutlined'
import { ApiError } from '@stockflow/api-client'
import type { LoginRequest } from '../types/stockflow'
import { identity } from '../services/stockflow'
import { errorMessage, expiredMessage, localizeValidation } from './presentation'

interface Props {
  expired: boolean
  onLogin: (credentials: LoginRequest) => Promise<void>
}

function feedback(error: unknown) {
  if (!(error instanceof ApiError)) return errorMessage(error)
  if (error.status === 401) return 'Correo electrónico o contraseña incorrectos.'
  if (error.status === 409) return 'No se pudo crear la cuenta. Revisa tus datos o inicia sesión si ya tienes una cuenta.'
  return errorMessage(error)
}

export default function AuthForm({ expired, onLogin }: Props) {
  const [creating, setCreating] = useState(false)
  const [displayName, setDisplayName] = useState('')
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [confirmation, setConfirmation] = useState('')
  const [visible, setVisible] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const [notice, setNotice] = useState<'expired' | 'registered' | ''>(expired ? 'expired' : '')
  const lock = useRef(false)

  function switchMode(register: boolean) {
    setCreating(register)
    setDisplayName('')
    setError('')
    setNotice('')
    setVisible(false)
    setPassword('')
    setConfirmation('')
  }

  useEffect(() => {
    if (!creating) return
    function back(event: Event) {
      event.preventDefault()
      if (!lock.current) switchMode(false)
    }
    window.addEventListener('stockflow:back', back)
    return () => window.removeEventListener('stockflow:back', back)
  }, [creating])

  async function submit(event: FormEvent) {
    event.preventDefault()
    if (lock.current) return
    setNotice('')
    if (creating && !displayName.trim()) return setError('Ingresa tu nombre.')
    if (!password.trim() || password.length < 15 || password.length > 128) {
      return setError('Usa una contraseña de 15 a 128 caracteres.')
    }
    if (creating && password !== confirmation) return setError('Las contraseñas no coinciden.')

    lock.current = true
    setBusy(true)
    setError('')
    try {
      const credentials = { email: email.trim(), password }
      if (creating) {
        await identity.register({ displayName: displayName.trim(), ...credentials })
        switchMode(false)
        setNotice('registered')
      } else {
        await onLogin(credentials)
      }
    } catch (error) {
      setError(feedback(error))
    } finally {
      lock.current = false
      setBusy(false)
    }
  }

  return (
    <Box component="main" sx={{ minHeight: '100dvh', display: 'grid', alignItems: 'center', py: 4 }}>
      <Container maxWidth="xs">
        <Stack spacing={3}>
          <Stack direction="row" spacing={1.5} sx={{ alignItems: 'center', justifyContent: 'center' }}>
            <Inventory2OutlinedIcon color="primary" sx={{ fontSize: 40 }} />
            <Typography variant="h4">StockFlow</Typography>
          </Stack>
          <Card sx={{ p: { xs: 2.5, sm: 4 } }}>
            <Stack spacing={2.5} component="form" onInvalid={localizeValidation} onSubmit={submit}>
              <Box>
                <Typography variant="h5" component="h1">
                  {creating ? 'Crea tu cuenta' : 'Te damos la bienvenida'}
                </Typography>
                <Typography variant="body2" color="text.secondary" sx={{ mt: 0.75 }}>
                  {creating ? 'Crea un espacio de trabajo para gestionar tu inventario.' : 'Inicia sesión para gestionar tu inventario y tus lotes.'}
                </Typography>
              </Box>
              {notice === 'expired' && <Alert severity="info">{expiredMessage}</Alert>}
              {notice === 'registered' && <Alert severity="success">Cuenta creada. Inicia sesión para acceder a tu espacio de trabajo.</Alert>}
              {error && <Alert severity="error">{error}</Alert>}
              {creating && (
                <TextField label="Nombre para mostrar" autoComplete="name" required disabled={busy}
                  value={displayName} onChange={event => setDisplayName(event.target.value)}
                  slotProps={{ htmlInput: { maxLength: 100 } }} />
              )}
              <TextField label="Correo electrónico" type="email" required disabled={busy}
                autoComplete={creating ? 'email' : 'username'}
                value={email} onChange={event => setEmail(event.target.value)}
                slotProps={{ htmlInput: { maxLength: 254, autoCapitalize: 'none', spellCheck: false } }} />
              <TextField label="Contraseña" type={visible ? 'text' : 'password'} required disabled={busy}
                autoComplete={creating ? 'new-password' : 'current-password'}
                helperText={creating ? 'Usa de 15 a 128 caracteres.' : undefined}
                value={password} onChange={event => setPassword(event.target.value)}
                slotProps={{
                  htmlInput: { maxLength: 128, minLength: 15, spellCheck: false, autoCapitalize: 'none' },
                  input: {
                    endAdornment: (
                      <InputAdornment position="end">
                        <IconButton aria-label={visible ? 'Ocultar contraseña' : 'Mostrar contraseña'}
                          onClick={() => setVisible(!visible)} edge="end">
                          {visible ? <VisibilityOffOutlinedIcon /> : <VisibilityOutlinedIcon />}
                        </IconButton>
                      </InputAdornment>
                    ),
                  },
                }} />
              {creating && (
                <TextField label="Confirmar contraseña" type="password" autoComplete="new-password"
                  required disabled={busy} value={confirmation}
                  slotProps={{ htmlInput: { maxLength: 128 } }}
                  onChange={event => setConfirmation(event.target.value)} />
              )}
              <Button type="submit" variant="contained" size="large" disabled={busy} sx={{ minHeight: 48 }}>
                {busy ? <CircularProgress color="inherit" size={22} aria-label="Procesando solicitud" /> : creating ? 'Crear cuenta' : 'Iniciar sesión'}
              </Button>
              <Button disabled={busy} onClick={() => switchMode(!creating)}>
                {creating ? '¿Ya tienes una cuenta? Inicia sesión' : 'Crear una cuenta'}
              </Button>
            </Stack>
          </Card>
        </Stack>
      </Container>
    </Box>
  )
}
