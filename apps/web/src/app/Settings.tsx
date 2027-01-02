import { useCallback, useRef, useState, type FormEvent, type ReactNode, type Ref } from 'react'
import {
  Alert, Autocomplete, Box, Button, Card, Chip, Divider, FormControlLabel, LinearProgress,
  Stack, Switch, TextField, Typography,
} from '@mui/material'
import type { Session } from '@stockflow/api-client'
import { formatNumber, formatTimestamp, localizeValidation, pageSize } from './presentation'
import { Pager } from './Records'
import { useAction, useLatest, type Notice } from './requests'
import type { NotificationSettings, Product, Thresholds } from '../types/stockflow'

const maxUnits = 1_000_000_000
const deliveryStatuses = {
  PENDING: { label: 'Pendiente', color: 'warning' },
  SENT: { label: 'Enviado', color: 'success' },
  FAILED: { label: 'Fallido', color: 'error' },
  SKIPPED: { label: 'Omitido', color: 'default' },
} as const

// The same address format that Notification Delivery accepts.
const label = '[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?'
const atom = "[A-Za-z0-9!#$%&'*+/=?^_`{|}~-]+"
const emailPattern = new RegExp(`^(?=[^@]{1,64}@)${atom}(?:\\.${atom})*@(?:${label}\\.)+${label}$`)

interface Props {
  session: Session
  products: Product[]
  revision: number
  onThresholds: (thresholds: Thresholds) => void
}

export default function Settings({ session, products, revision, onThresholds }: Props) {
  const { api, token, can } = session

  const loadThresholds = useCallback(async () => {
    const thresholds = await api.loadThresholds(token)
    onThresholds(thresholds)
    return {
      value: thresholds.lowStockThreshold,
      products: thresholds.rules.map(rule => ({ productId: rule.productId, value: rule.lowStockThreshold })),
    }
  }, [api, token, onThresholds])

  const loadTargets = useCallback(async () => {
    const [{ targetStock }, targets] = await Promise.all([
      api.getReplenishmentSettings(token), api.listTargets(token),
    ])
    return {
      value: targetStock,
      products: targets.map(target => ({ productId: target.productId, value: target.targetStock })),
    }
  }, [api, token])

  return (
    <Stack spacing={2.5}>
      {can('monitoring.read') && (
        <ProductLimits title="Umbrales de stock bajo" defaultLabel="Umbral predeterminado"
          valueLabel="Umbral" min={0} products={products} revision={revision}
          help="Un producto tiene stock bajo cuando su cantidad es igual o menor que su umbral."
          writable={can('monitoring.write')} load={loadThresholds}
          saveDefault={value => api.updateMonitoringSettings(token, { lowStockThreshold: value })}
          saveProduct={(id, value) => api.saveRule(token, id, { lowStockThreshold: value })}
          deleteProduct={id => api.deleteRule(token, id)} />
      )}
      {can('notifications.read') && <Notifications session={session} revision={revision} />}
      {can('replenishment.read') && (
        <ProductLimits title="Stock objetivo" defaultLabel="Objetivo predeterminado"
          valueLabel="Objetivo" min={1} products={products} revision={revision}
          help="Las sugerencias de reposición calculan las unidades que faltan para llegar al objetivo."
          writable={can('replenishment.write')} load={loadTargets}
          saveDefault={value => api.updateReplenishmentSettings(token, { targetStock: value })}
          saveProduct={(id, value) => api.saveTarget(token, id, { targetStock: value })}
          deleteProduct={id => api.deleteTarget(token, id)} />
      )}
    </Stack>
  )
}

function Section({ title, help, result, notice, onClose, children }: {
  title: string
  help: string
  result: { error?: string } | undefined
  notice: Notice | undefined
  onClose: () => void
  children: ReactNode
}) {
  return (
    <Card component="section" aria-label={title} sx={{ p: 2 }}>
      <Stack spacing={2}>
        <Box>
          <Typography variant="h6">{title}</Typography>
          <Typography variant="body2" color="text.secondary">{help}</Typography>
        </Box>
        {!result && <LinearProgress aria-label={`Cargando ${title.toLowerCase()}`} />}
        {result?.error && <Alert severity="error">Configuración no disponible. {result.error}</Alert>}
        {notice && <Alert severity={notice.severity} onClose={onClose}>{notice.text}</Alert>}
        {children}
      </Stack>
    </Card>
  )
}

function UnitsField({ label, min, value, busy, onChange, inputRef }: {
  label: string, min: number, value: string, busy: boolean, onChange: (value: string) => void
  inputRef?: Ref<HTMLInputElement>
}) {
  return (
    <TextField label={label} type="number" required disabled={busy} value={value} inputRef={inputRef}
      sx={{ minWidth: 0, flex: 1, maxWidth: { sm: 220 } }} onChange={event => onChange(event.target.value)}
      slotProps={{ htmlInput: { min, max: maxUnits, step: 1, inputMode: 'numeric' } }} />
  )
}

interface LimitsProps {
  title: string
  help: string
  defaultLabel: string
  valueLabel: string
  min: number
  products: Product[]
  revision: number
  writable: boolean
  load: () => Promise<{ value: number, products: { productId: string, value: number }[] }>
  saveDefault: (value: number) => Promise<unknown>
  saveProduct: (productId: string, value: number) => Promise<unknown>
  deleteProduct: (productId: string) => Promise<unknown>
}

/** A default number of units and the products that have their own one. */
function ProductLimits(props: LimitsProps) {
  const { title, help, defaultLabel, valueLabel, min, products, revision, writable, load } = props
  const [updates, setUpdates] = useState(0)
  const [productId, setProductId] = useState('')
  const [value, setValue] = useState('')
  const [offset, setOffset] = useState(0)
  const input = useRef<HTMLInputElement>(null)
  const { busy, notice, setNotice, run } = useAction()
  const result = useLatest(load, `${revision}-${updates}`)
  const data = result?.data

  function productLabel(id: string) {
    const product = products.find(item => item.id === id)
    return product ? `${product.name} — ${product.sku}` : id
  }

  async function save(units: string, action: (units: number) => Promise<unknown>, success: string) {
    const number = Number(units)
    if (!units || !Number.isInteger(number) || number < min || number > maxUnits) {
      setNotice({ severity: 'error',
        text: `Ingresa un número entero entre ${formatNumber(min)} y ${formatNumber(maxUnits)}.` })
      return false
    }
    const saved = await run(() => action(number), success)
    if (saved) setUpdates(current => current + 1)
    return saved
  }

  function edit(id: string, units: string) {
    setProductId(id)
    setValue(units)
  }

  async function saveProduct(event: FormEvent) {
    event.preventDefault()
    if (!productId) return setNotice({ severity: 'error', text: 'Selecciona un producto.' })
    if (await save(value, units => props.saveProduct(productId, units), `${valueLabel} del producto guardado.`)) {
      edit('', '')
    }
  }

  async function remove(id: string) {
    if (await run(() => props.deleteProduct(id), `${valueLabel} del producto eliminado. Se usa el predeterminado.`)) {
      if (id === productId) edit('', '')
      setUpdates(current => current + 1)
    }
  }

  const limits = (data?.products ?? []).map(item => ({ ...item, label: productLabel(item.productId) }))
    .sort((a, b) => a.label.localeCompare(b.label, 'es'))
  const own = new Set(limits.map(item => item.productId))
  const editing = own.has(productId)
  const options = products.filter(product => product.active !== false && !own.has(product.id))
  // Deleting the last product of a page leaves the page before it.
  const start = Math.min(offset, Math.max(0, Math.ceil(limits.length / pageSize) - 1) * pageSize)

  return (
    <Section title={title} help={help} result={result} notice={notice} onClose={() => setNotice(undefined)}>
      {data && (
        <>
          {writable ? (
            <DefaultForm key={data.value} label={defaultLabel} min={min} saved={data.value} busy={busy}
              onSave={units => void save(units, props.saveDefault, `${defaultLabel} actualizado.`)} />
          ) : (
            <Typography>{defaultLabel}: {formatNumber(data.value)} unidades</Typography>
          )}
          <Divider />
          <Typography sx={{ fontWeight: 700 }}>Productos con su propio valor</Typography>
          {writable && (
            <Stack component="form" onInvalid={localizeValidation} onSubmit={saveProduct} spacing={1.5}>
              {editing ? (
                <Typography sx={{ overflowWrap: 'anywhere' }}>{productLabel(productId)}</Typography>
              ) : (
                <Autocomplete options={options} getOptionLabel={product => `${product.name} — ${product.sku}`}
                  getOptionKey={product => product.id} disabled={busy}
                  slotProps={{ listbox: { sx: { overflowWrap: 'anywhere' } } }}
                  isOptionEqualToValue={(option, current) => option.id === current.id}
                  value={options.find(product => product.id === productId) ?? null}
                  onChange={(_, product) => setProductId(product?.id ?? '')}
                  renderInput={params => <TextField {...params} label="Producto" required />} />
              )}
              <Stack direction="row" spacing={1} useFlexGap sx={{ alignItems: 'center', flexWrap: 'wrap' }}>
                <UnitsField label={valueLabel} min={min} value={value} busy={busy} onChange={setValue} inputRef={input} />
                <Button type="submit" variant="outlined" disabled={busy}>{editing ? 'Guardar' : 'Agregar'}</Button>
                {editing && <Button disabled={busy} onClick={() => edit('', '')}>Cancelar</Button>}
              </Stack>
            </Stack>
          )}
          {limits.length === 0 && (
            <Typography variant="body2" color="text.secondary">
              Todos los productos usan el valor predeterminado.
            </Typography>
          )}
          {limits.slice(start, start + pageSize).map(item => (
            <Box key={item.productId} component="article" sx={{ display: 'flex', flexWrap: 'wrap',
              alignItems: 'center', columnGap: 1.5, borderTop: '1px solid', borderColor: 'divider', pt: 1 }}>
              <Typography variant="body2" sx={{ flex: '1 1 180px', minWidth: 0, overflowWrap: 'anywhere' }}>
                {item.label}
              </Typography>
              <Typography sx={{ fontWeight: 700 }}>{formatNumber(item.value)}</Typography>
              {writable && (
                <Box>
                  <Button disabled={busy} onClick={() => {
                    edit(item.productId, String(item.value))
                    input.current?.focus()
                  }}>Cambiar</Button>
                  <Button color="error" disabled={busy} onClick={() => void remove(item.productId)}>Eliminar</Button>
                </Box>
              )}
            </Box>
          ))}
          {limits.length > pageSize && (
            <Pager offset={start} more={start + pageSize < limits.length} onChange={setOffset} />
          )}
        </>
      )}
    </Section>
  )
}

function DefaultForm({ label, min, saved, busy, onSave }: {
  label: string, min: number, saved: number, busy: boolean, onSave: (value: string) => void
}) {
  const [value, setValue] = useState(String(saved))
  return (
    <Stack component="form" onInvalid={localizeValidation} direction="row" spacing={1} sx={{ alignItems: 'center' }}
      onSubmit={event => { event.preventDefault(); onSave(value) }}>
      <UnitsField label={label} min={min} value={value} busy={busy} onChange={setValue} />
      <Button type="submit" variant="outlined" sx={{ flexShrink: 0 }}
        disabled={busy || value === String(saved)}>Guardar</Button>
    </Stack>
  )
}

function Notifications({ session, revision }: { session: Session, revision: number }) {
  const { api, token, can } = session
  const [updates, setUpdates] = useState(0)
  const { busy, notice, setNotice, run } = useAction()
  const result = useLatest(useCallback(async () => {
    const [settings, deliveries] = await Promise.all([
      api.getNotificationSettings(token), api.listDeliveries(token, 10),
    ])
    return { settings, deliveries }
  }, [api, token]), `${revision}-${updates}`)
  const data = result?.data

  async function save({ recipientEmail, enabled }: NotificationSettings) {
    if (enabled && !recipientEmail) {
      return setNotice({ severity: 'error', text: 'Ingresa un destinatario para activar los avisos.' })
    }
    if (recipientEmail && (recipientEmail.length > 254 || !emailPattern.test(recipientEmail))) {
      return setNotice({ severity: 'error', text: 'Ingresa un correo electrónico válido.' })
    }
    if (await run(() => api.updateNotificationSettings(token, { recipientEmail, enabled }),
      'Avisos por correo actualizados.')) setUpdates(value => value + 1)
  }

  return (
    <Section title="Avisos por correo" result={result} notice={notice} onClose={() => setNotice(undefined)}
      help="Se envía un correo cuando se abre una alerta de stock bajo.">
      {data && (
        <>
          {can('notifications.write') ? (
            <NotificationForm key={`${data.settings.recipientEmail}-${data.settings.enabled}`}
              settings={data.settings} busy={busy} onSave={settings => void save(settings)} />
          ) : (
            <Box sx={{ overflowWrap: 'anywhere' }}>
              <Typography>Destinatario: {data.settings.recipientEmail ?? '—'}</Typography>
              <Typography>Avisos {data.settings.enabled ? 'activados' : 'desactivados'}</Typography>
            </Box>
          )}
          <Divider />
          <Typography sx={{ fontWeight: 700 }}>Últimos avisos</Typography>
          {data.deliveries.length === 0 && (
            <Typography variant="body2" color="text.secondary">No se han generado avisos.</Typography>
          )}
          {data.deliveries.map(delivery => (
            <Stack key={delivery.id} component="article" direction="row" spacing={1.5}
              sx={{ alignItems: 'center', justifyContent: 'space-between' }}>
              <Box sx={{ minWidth: 0, overflowWrap: 'anywhere' }}>
                <Typography variant="body2">{delivery.productName ?? delivery.productId}</Typography>
                <Typography variant="body2" color="text.secondary">
                  {formatTimestamp(new Date(delivery.createdAt))}
                </Typography>
              </Box>
              <Chip size="small" color={deliveryStatuses[delivery.status].color}
                label={deliveryStatuses[delivery.status].label} />
            </Stack>
          ))}
        </>
      )}
    </Section>
  )
}

function NotificationForm({ settings, busy, onSave }: {
  settings: NotificationSettings, busy: boolean, onSave: (settings: NotificationSettings) => void
}) {
  const [recipient, setRecipient] = useState(settings.recipientEmail ?? '')
  const [enabled, setEnabled] = useState(settings.enabled)
  return (
    <Stack component="form" onInvalid={localizeValidation} spacing={1.5} onSubmit={event => {
      event.preventDefault()
      onSave({ recipientEmail: recipient.trim() || null, enabled })
    }}>
      <TextField label="Destinatario" type="email" required={enabled} disabled={busy} value={recipient}
        sx={{ maxWidth: { sm: 480 } }} slotProps={{ htmlInput: { maxLength: 254 } }}
        onChange={event => setRecipient(event.target.value)} />
      <FormControlLabel disabled={busy} label="Enviar avisos por correo" control={
        <Switch checked={enabled} onChange={event => setEnabled(event.target.checked)} />
      } />
      <Box><Button type="submit" variant="outlined" disabled={busy}>Guardar</Button></Box>
    </Stack>
  )
}
