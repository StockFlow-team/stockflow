import { useCallback, useState } from 'react'
import { Alert, Box, Button, Card, Chip, Stack, Typography } from '@mui/material'
import type { Session } from '@stockflow/api-client'
import { formatNumber, formatTimestamp, pageSize } from './presentation'
import { Records, StatusFilter } from './Records'
import { useAction, useLatest } from './requests'
import type { AlertStatus, StockAlert } from '../types/stockflow'

const statuses = {
  OPEN: { label: 'Abierta', color: 'error' },
  ACKNOWLEDGED: { label: 'Reconocida', color: 'warning' },
  RESOLVED: { label: 'Resuelta', color: 'success' },
} as const

interface Props {
  session: Session
  productName: (id: string) => string
  revision: number
  onChanged: () => void
}

export default function Alerts({ session, productName, revision, onChanged }: Props) {
  const { api, token, can } = session
  const [status, setStatus] = useState<AlertStatus | ''>('')
  const [offset, setOffset] = useState(0)
  const [updates, setUpdates] = useState(0)
  const { busy, notice, setNotice, run } = useAction()
  const page = useLatest(useCallback(() => api.listAlerts(token, {
    status: status || undefined, offset, limit: pageSize + 1,
  }), [api, token, status, offset]), `${revision}-${updates}`, true)

  async function acknowledge(alert: StockAlert) {
    const outdated = await run(() => api.acknowledgeAlert(token, alert.id), 'Alerta reconocida.',
      'La alerta ya se resolvió y no se puede reconocer. La lista se actualizó.')
    if (!outdated) return
    setUpdates(value => value + 1)
    onChanged()
  }

  return (
    <Stack spacing={2.5}>
      <Typography color="text.secondary">
        Una alerta se abre cuando un producto entra en stock bajo y se resuelve cuando se recupera.
      </Typography>
      {notice && <Alert severity={notice.severity} onClose={() => setNotice(undefined)}>{notice.text}</Alert>}
      <StatusFilter statuses={statuses} value={status}
        onChange={value => { setStatus(value); setOffset(0) }} />
      <Records title="Alertas" result={page} offset={offset} onOffset={setOffset}>
        {alert => (
          <Card key={alert.id} component="article" sx={{ p: 2, display: 'grid', gap: 1.5,
            alignItems: 'center', gridTemplateColumns: {
              xs: 'minmax(0, 1fr) auto', md: 'minmax(0, 1fr) 120px 120px',
            } }}>
            <Box sx={{ overflowWrap: 'anywhere' }}>
              <Typography sx={{ fontWeight: 700 }}>{productName(alert.productId)}</Typography>
              <Typography variant="body2">
                Cantidad: {formatNumber(alert.quantity)} · Umbral: {formatNumber(alert.threshold)}
              </Typography>
              <Typography variant="body2" color="text.secondary">
                Abierta el {formatTimestamp(new Date(alert.openedAt))}
              </Typography>
            </Box>
            <Box><Chip size="small" color={statuses[alert.status].color} label={statuses[alert.status].label} /></Box>
            {alert.status === 'OPEN' && can('alerts.write') && (
              <Button variant="outlined" disabled={busy} sx={{ gridColumn: { xs: '1 / -1', md: 'auto' } }}
                onClick={() => void acknowledge(alert)}>Reconocer</Button>
            )}
          </Card>
        )}
      </Records>
    </Stack>
  )
}
