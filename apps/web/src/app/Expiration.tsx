import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import {
  Alert, Autocomplete, Box, Button, Card, Chip, Dialog, DialogActions, DialogContent,
  DialogTitle, LinearProgress, MenuItem, Stack, TextField, Typography,
} from '@mui/material'
import AddIcon from '@mui/icons-material/Add'
import { ApiError, type Session } from '@stockflow/api-client'
import { errorMessage, formatDate, formatNumber, formatTimestamp, localizeValidation } from './presentation'
import type { ExpirationStatus, ExpirationSummary, Product, ProductBatch } from '../types/stockflow'

const statuses = {
  VALID: { label: 'Vigente', color: 'success', count: 'valid' },
  EXPIRING_SOON: { label: 'Próximo a caducar', color: 'warning', count: 'expiringSoon' },
  EXPIRES_TODAY: { label: 'Caduca hoy', color: 'error', count: 'expiresToday' },
  EXPIRED: { label: 'Caducado', color: 'error', count: 'expired' },
  CLOSED: { label: 'Cerrado', color: 'default', count: 'closed' },
} as const
const filters = Object.keys(statuses) as ExpirationStatus[]
const pageSize = 10

// Discard late responses after filter changes, refresh or unmount.
function useResult<T>(request: () => Promise<T>, revision: string) {
  const [result, setResult] = useState<{
    request: typeof request, revision: string, data?: T, error?: string
  }>()
  useEffect(() => {
    let active = true
    request().then(data => {
      if (active) setResult({ request, revision, data })
    }).catch(error => {
      if (active) setResult({ request, revision, error: errorMessage(error) })
    })
    return () => { active = false }
  }, [request, revision])
  return result?.request === request && result.revision === revision ? result : undefined
}

function productLabel(product: Product) {
  return `${product.name} — ${product.sku}`
}

function Status({ status }: { status: ExpirationStatus }) {
  const { label, color } = statuses[status]
  return <Chip size="small" color={color} label={label} />
}

function Overview({ summary }: { summary: ExpirationSummary }) {
  return (
    <Box>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 1.5 }}>
        Lotes al {formatDate(summary.asOf)} · Aviso con {formatNumber(summary.warningDays)}{' '}
        {summary.warningDays === 1 ? 'día' : 'días'} de anticipación
      </Typography>
      <Box sx={{ display: 'grid', gap: 1.5, gridTemplateColumns: {
        xs: 'repeat(2, minmax(0, 1fr))', sm: 'repeat(5, minmax(0, 1fr))',
      } }}>
        {filters.map(status => {
          const { color, label, count } = statuses[status]
          return (
            <Card key={status} sx={{
              p: 2, display: 'flex', flexDirection: 'column',
              justifyContent: 'space-between', overflowWrap: 'anywhere',
            }}>
              <Typography variant="body2" color="text.secondary">{label}</Typography>
              <Typography variant="h4" color={color === 'default' ? 'text.secondary' : color}
                sx={{ fontSize: { xs: '1.625rem', md: '2.125rem' } }}>
                {formatNumber(summary[count])}
              </Typography>
            </Card>
          )
        })}
      </Box>
    </Box>
  )
}

interface Props {
  session: Session
  products: Product[]
  revision: number
}

export default function Expiration({ session, products, revision }: Props) {
  const { api, token, can } = session
  const writable = can('expiration.write')
  const [productId, setProductId] = useState('')
  const [status, setStatus] = useState<ExpirationStatus | ''>('')
  const [offset, setOffset] = useState(0)
  const [updates, setUpdates] = useState(0)
  const [selected, setSelected] = useState<string>()
  const [notice, setNotice] = useState('')
  const version = `${revision}-${updates}`
  const overview = useResult(useCallback(() => api.expirationSummary(token), [api, token]), version)
  const settings = useResult(useCallback(() => api.getExpirationSettings(token), [api, token]), version)
  const page = useResult(useCallback(() => api.listBatches(token, {
    productId: productId || undefined, status: status || undefined, offset, limit: pageSize + 1,
  }), [api, token, productId, status, offset]), version)

  function productName(id: string) {
    const product = products.find(item => item.id === id)
    return product ? productLabel(product) : `Producto ${id}`
  }

  function changed(text: string) {
    setSelected(undefined)
    setNotice(text)
    setOffset(0)
    if (selected === 'new') {
      setStatus('')
      setProductId('')
    }
    setUpdates(value => value + 1)
  }

  const active = products.filter(product => product.active === true)
  return (
    <Stack spacing={2.5}>
      {notice && <Alert severity="success" onClose={() => setNotice('')}>{notice}</Alert>}
      {overview?.error && <Alert severity="error">Resumen no disponible. {overview.error}</Alert>}
      {!overview && <LinearProgress aria-label="Cargando resumen" />}
      {overview?.data && <Overview summary={overview.data} />}
      {settings?.error && <Alert severity="error">Configuración no disponible. {settings.error}</Alert>}
      {settings?.data && writable && (
        <Threshold session={session} days={settings.data.warningDays} onSaved={changed} />
      )}
      <Stack direction="row" sx={{ justifyContent: 'space-between', alignItems: 'center' }}>
        <Typography variant="h6">Lotes</Typography>
        {writable && can('catalog.read') && (
          <Button variant="contained" startIcon={<AddIcon />} disabled={!active.length}
            onClick={() => setSelected('new')}>Nuevo lote</Button>
        )}
      </Stack>
      {writable && !active.length && (
        <Alert severity="info">Para registrar un lote, necesitas un producto activo en el catálogo.</Alert>
      )}
      <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2}>
        <Autocomplete fullWidth options={products} getOptionLabel={productLabel} sx={{ minWidth: 0 }}
          slotProps={{ listbox: { sx: { overflowWrap: 'anywhere' } } }}
          isOptionEqualToValue={(option, value) => option.id === value.id}
          value={products.find(product => product.id === productId) ?? null}
          onChange={(_, product) => { setProductId(product?.id ?? ''); setOffset(0) }}
          renderInput={params => <TextField {...params} label="Filtrar por producto" />} />
        <TextField select label="Estado" value={status} sx={{ minWidth: 200 }}
          onChange={event => { setStatus(event.target.value as ExpirationStatus | ''); setOffset(0) }}>
          <MenuItem value="">Todos los estados</MenuItem>
          {filters.map(key => <MenuItem key={key} value={key}>{statuses[key].label}</MenuItem>)}
        </TextField>
      </Stack>
      {!page && <LinearProgress aria-label="Cargando lotes" />}
      {page?.error && <Alert severity="error">Lista de lotes no disponible. {page.error}</Alert>}
      {page?.data && (
        <>
          {page.data.length === 0 && <Typography color="text.secondary">No se encontraron lotes.</Typography>}
          <Stack spacing={1}>
            {page.data.slice(0, pageSize).map(batch => (
              <Card key={batch.id} component="article" sx={{ p: 2, display: 'grid', gap: 1.5,
                alignItems: 'center', gridTemplateColumns: {
                  xs: 'minmax(0, 1fr) auto', md: 'minmax(0, 1fr) auto auto auto',
                } }}>
                <Box sx={{ overflowWrap: 'anywhere' }}>
                  <Typography sx={{ fontWeight: 700 }}>{batch.batchCode}</Typography>
                  <Typography variant="body2" color="text.secondary">{productName(batch.productId)}</Typography>
                </Box>
                <Box><Status status={batch.status} /></Box>
                <Typography variant="body2">Caduca el {formatDate(batch.expiresOn)}</Typography>
                <Button onClick={() => setSelected(batch.id)}>Detalles</Button>
              </Card>
            ))}
          </Stack>
          <Stack direction="row" sx={{ alignItems: 'center', justifyContent: 'space-between' }}>
            <Button disabled={!offset} onClick={() => setOffset(offset - pageSize)}>Anterior</Button>
            <Typography variant="body2">Página {formatNumber(1 + offset / pageSize)}</Typography>
            <Button disabled={page.data.length <= pageSize || offset >= 10000}
              onClick={() => setOffset(offset + pageSize)}>Siguiente</Button>
          </Stack>
        </>
      )}
      {selected && (
        <BatchDialog session={session} id={selected} active={active} productName={productName}
          onCancel={() => setSelected(undefined)} onSaved={changed} />
      )}
    </Stack>
  )
}

function Threshold({ session, days, onSaved }: {
  session: Session, days: number, onSaved: (notice: string) => void
}) {
  const [value, setValue] = useState(String(days))
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const lock = useRef(false)
  async function save(event: FormEvent) {
    event.preventDefault()
    if (lock.current) return
    const warningDays = Number(value)
    if (!Number.isInteger(warningDays) || warningDays < 1 || warningDays > 365) {
      return setError('Ingresa un número entero entre 1 y 365.')
    }
    lock.current = true
    setBusy(true)
    setError('')
    try {
      await session.api.updateExpirationSettings(session.token, { warningDays })
      onSaved('Plazo de aviso actualizado.')
    } catch (error) {
      setError(errorMessage(error))
    } finally {
      setBusy(false)
      lock.current = false
    }
  }
  return (
    <Stack spacing={1}>
      <Stack component="form" onInvalid={localizeValidation} direction="row" spacing={1} onSubmit={save} sx={{ alignItems: 'center' }}>
        <TextField label="Días de aviso" type="number" required disabled={busy} value={value}
          sx={{ minWidth: 0, flex: 1, maxWidth: 180 }} onChange={event => setValue(event.target.value)}
          slotProps={{ htmlInput: { min: 1, max: 365, step: 1, inputMode: 'numeric' } }} />
        <Button type="submit" sx={{ flexShrink: 0 }} disabled={busy || Number(value) === days}>Guardar plazo</Button>
      </Stack>
      {error && <Alert severity="error">{error}</Alert>}
    </Stack>
  )
}

interface DialogProps {
  session: Session
  id: string
  active: Product[]
  productName: (id: string) => string
  onCancel: () => void
  onSaved: (notice: string) => void
}

function BatchDialog(props: DialogProps) {
  const { id, session, onCancel } = props
  const batch = useResult(useCallback(async () => id === 'new'
    ? null : session.api.getBatch(session.token, id), [id, session]), id)
  if (batch && !batch.error) return <BatchForm {...props} batch={batch.data ?? null} />
  return (
    <Dialog open onClose={onCancel} fullWidth maxWidth="sm">
      <DialogTitle>Detalles del lote</DialogTitle>
      <DialogContent>{batch?.error ? <Alert severity="error">{batch.error}</Alert> : <LinearProgress aria-label="Cargando detalles del lote" />}</DialogContent>
      <DialogActions><Button onClick={onCancel}>Cancelar</Button></DialogActions>
    </Dialog>
  )
}

function BatchForm({ session, active, batch, productName, onCancel, onSaved }:
  DialogProps & { batch: ProductBatch | null }) {
  const { api, token, can } = session
  const [mode, setMode] = useState<'create' | 'details' | 'edit' | 'close'>(batch ? 'details' : 'create')
  const [product, setProduct] = useState<Product | null>(null)
  const [code, setCode] = useState(batch?.batchCode ?? '')
  const [manufactured, setManufactured] = useState(batch?.manufacturedOn ?? '')
  const [expires, setExpires] = useState(batch?.expiresOn ?? '')
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const lock = useRef(false)
  const editable = can('expiration.write') && batch?.status !== 'CLOSED'
  const titles = { create: 'Nuevo lote', details: 'Detalles del lote', edit: 'Editar lote', close: '¿Cerrar el lote?' }

  async function save(event: FormEvent) {
    event.preventDefault()
    if (lock.current || !editable || mode === 'details') return
    if (mode !== 'close') {
      if (!batch && !product) return setError('Selecciona un producto activo.')
      if (!/^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$/.test(code.trim())) {
        return setError('Empieza con una letra o un número. Usa solo letras de la A a la Z, números, puntos, guiones y guiones bajos.')
      }
      if (!expires || (manufactured && manufactured > expires)) {
        return setError('La fecha de fabricación no puede ser posterior a la fecha de caducidad.')
      }
    }
    lock.current = true
    setBusy(true)
    setError('')
    try {
      const details = { batchCode: code.trim(), manufacturedOn: manufactured || null, expiresOn: expires }
      if (mode === 'close' && batch) {
        await api.closeBatch(token, batch.id)
        onSaved('Lote cerrado.')
      } else if (batch) {
        await api.updateBatch(token, batch.id, details)
        onSaved('Lote actualizado.')
      } else if (product) {
        await api.registerBatch(token, { ...details, productId: product.id })
        onSaved('Lote registrado.')
      }
    } catch (error) {
      setError(error instanceof ApiError && error.status === 409
        ? 'El código ya existe, el lote está cerrado o el producto está inactivo.' : errorMessage(error))
    } finally {
      lock.current = false
      setBusy(false)
    }
  }

  return (
    <Dialog open fullWidth maxWidth="sm" onClose={busy ? undefined : onCancel}
      sx={{ '& .MuiDialog-paper': { m: 2, width: 'calc(100% - 32px)' }, '& .MuiButton-root': { minHeight: 44 } }}>
      <DialogTitle>{titles[mode]}</DialogTitle>
      <Box component="form" onInvalid={localizeValidation} onSubmit={save} sx={{ overflowY: 'auto' }}>
        <DialogContent sx={{ pt: 1 }}>
          <Stack spacing={2.5}>
            {error && <Alert severity="error">{error}</Alert>}
            {batch ? (
              <Box sx={{ overflowWrap: 'anywhere' }}>
                <Typography variant="h6">{batch.batchCode}</Typography>
                <Typography>{productName(batch.productId)}</Typography>
              </Box>
            ) : (
              <Autocomplete options={active} getOptionLabel={productLabel} disabled={busy}
                slotProps={{ listbox: { sx: { overflowWrap: 'anywhere' } } }}
                isOptionEqualToValue={(option, value) => option.id === value.id}
                value={product} onChange={(_, value) => setProduct(value)}
                renderInput={params => <TextField {...params} label="Producto" required />} />
            )}
            {mode === 'details' && batch && (
              <Box>
                <Status status={batch.status} />
                <Typography sx={{ mt: 2 }}>Fecha de fabricación: {batch.manufacturedOn ? formatDate(batch.manufacturedOn) : '—'}</Typography>
                <Typography>Fecha de caducidad: {formatDate(batch.expiresOn)}</Typography>
                {batch.closedAt && <Typography>Fecha de cierre: {formatTimestamp(new Date(batch.closedAt))}</Typography>}
              </Box>
            )}
            {mode === 'close' && <Alert severity="warning">
              El cierre es definitivo. El lote permanecerá en el historial y ya no podrás editarlo. Las existencias se mantendrán sin cambios.
            </Alert>}
            {(mode === 'edit' || mode === 'create') && (
              <>
                <TextField label="Código de lote" value={code} required disabled={busy}
                  slotProps={{ htmlInput: { maxLength: 64 } }} onChange={event => setCode(event.target.value)} />
                <TextField label="Fecha de fabricación" type="date" value={manufactured} disabled={busy}
                  slotProps={{ inputLabel: { shrink: true } }} onChange={event => setManufactured(event.target.value)} />
                <TextField label="Fecha de caducidad" type="date" value={expires} required disabled={busy}
                  slotProps={{ inputLabel: { shrink: true } }} onChange={event => setExpires(event.target.value)} />
              </>
            )}
          </Stack>
        </DialogContent>
        <DialogActions disableSpacing sx={{ flexWrap: 'wrap', gap: 1, px: 2, pb: 2 }}>
          <Button disabled={busy} onClick={onCancel}>{mode === 'details' ? 'Listo' : 'Cancelar'}</Button>
          {mode === 'details' && editable && (
            <>
              <Button color="error" onClick={() => setMode('close')}>Cerrar lote</Button>
              <Button variant="contained" onClick={() => setMode('edit')}>Editar lote</Button>
            </>
          )}
          {mode !== 'details' && (
            <Button variant="contained" disabled={busy} type="submit" color={mode === 'close' ? 'error' : 'primary'}>
              {mode === 'close' ? 'Confirmar cierre' : mode === 'create' ? 'Registrar lote' : 'Guardar cambios'}
            </Button>
          )}
        </DialogActions>
      </Box>
    </Dialog>
  )
}
