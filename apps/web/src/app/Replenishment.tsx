import { useCallback, useState } from 'react'
import { Alert, Box, Button, Card, Chip, Stack, Typography } from '@mui/material'
import type { Session } from '@stockflow/api-client'
import { formatNumber, formatTimestamp, pageSize } from './presentation'
import { Records, StatusFilter } from './Records'
import { useAction, useLatest } from './requests'
import type { Product, ReplenishmentSuggestion, SuggestionStatus } from '../types/stockflow'

const statuses = {
  PENDING: { label: 'Pendiente', color: 'warning' },
  ACCEPTED: { label: 'Aceptada', color: 'success' },
  DISMISSED: { label: 'Descartada', color: 'default' },
  CLOSED: { label: 'Cerrada', color: 'default' },
} as const

interface Props {
  session: Session
  products: Product[]
  revision: number
  onEntry: (productId: string, quantity: number) => void
}

export default function Replenishment({ session, products, revision, onEntry }: Props) {
  const { api, token, can } = session
  const [status, setStatus] = useState<SuggestionStatus | ''>('PENDING')
  const [offset, setOffset] = useState(0)
  const [updates, setUpdates] = useState(0)
  const [accepted, setAccepted] = useState<ReplenishmentSuggestion>()
  const { busy, notice, setNotice, run } = useAction()
  const page = useLatest(useCallback(() => api.listSuggestions(token, {
    status: status || undefined, offset, limit: pageSize + 1,
  }), [api, token, status, offset]), `${revision}-${updates}`, true)

  async function decide({ id }: ReplenishmentSuggestion, decision: 'accept' | 'dismiss') {
    setAccepted(undefined)
    const outdated = await run(async () => {
      const suggestion = await api.decideSuggestion(token, id, decision)
      if (decision === 'accept') setAccepted(suggestion)
    }, decision === 'accept'
      ? 'Sugerencia aceptada. Las existencias no cambiaron.' : 'Sugerencia descartada.',
    'La sugerencia ya se decidió o se cerró. La lista se actualizó.')
    if (outdated) setUpdates(value => value + 1)
  }

  // The movement form only offers active products of the catalog.
  function entryButton({ productId, suggestedUnits }: ReplenishmentSuggestion) {
    return can('inventory.write') &&
      products.some(product => product.id === productId && product.active !== false) && (
      <Button onClick={() => onEntry(productId, suggestedUnits)}>Preparar entrada</Button>
    )
  }

  return (
    <Stack spacing={2.5}>
      <Alert severity="info">
        Aceptar una sugerencia solo registra la decisión. Las existencias cambian cuando registras
        el movimiento de entrada.
      </Alert>
      {notice && (
        <Alert severity={notice.severity} onClose={() => setNotice(undefined)}>
          {notice.text}
          {notice.severity === 'success' && accepted && <Box>{entryButton(accepted)}</Box>}
        </Alert>
      )}
      <StatusFilter statuses={statuses} value={status}
        onChange={value => { setStatus(value); setOffset(0) }} />
      <Records title="Sugerencias" result={page} offset={offset} onOffset={setOffset}>
        {suggestion => {
          const product = products.find(item => item.id === suggestion.productId)
          const sku = product?.sku ?? suggestion.productSku
          return (
            <Card key={suggestion.id} component="article" sx={{ p: 2, display: 'grid', gap: 1.5,
              alignItems: 'center', gridTemplateColumns: {
                xs: 'minmax(0, 1fr) auto', md: 'minmax(0, 1fr) 140px 110px 220px',
              } }}>
              <Box sx={{ overflowWrap: 'anywhere' }}>
                <Typography sx={{ fontWeight: 700 }}>
                  {product?.name ?? suggestion.productName ?? suggestion.productId}{sku && ` — ${sku}`}
                </Typography>
                <Typography variant="body2">
                  Cantidad: {formatNumber(suggestion.quantity)} · Objetivo: {formatNumber(suggestion.targetStock)}
                </Typography>
                <Typography variant="body2" color="text.secondary">
                  Creada el {formatTimestamp(new Date(suggestion.createdAt))}
                </Typography>
              </Box>
              <Typography sx={{ fontWeight: 700, gridColumn: { xs: '1', md: 'auto' }, gridRow: { xs: 2, md: 'auto' } }}>
                Reponer {formatNumber(suggestion.suggestedUnits)}
              </Typography>
              <Box>
                <Chip size="small" color={statuses[suggestion.status].color} label={statuses[suggestion.status].label} />
              </Box>
              <Stack direction="row" spacing={1} sx={{
                gridColumn: { xs: '1 / -1', md: 'auto' }, justifyContent: { md: 'flex-end' },
                '&:empty': { display: 'none' },
              }}>
                {suggestion.status === 'PENDING' && can('replenishment.write') && (
                  <>
                    <Button variant="contained" disabled={busy}
                      onClick={() => void decide(suggestion, 'accept')}>Aceptar</Button>
                    <Button disabled={busy}
                      onClick={() => void decide(suggestion, 'dismiss')}>Descartar</Button>
                  </>
                )}
                {suggestion.status === 'ACCEPTED' && entryButton(suggestion)}
              </Stack>
            </Card>
          )
        }}
      </Records>
    </Stack>
  )
}
