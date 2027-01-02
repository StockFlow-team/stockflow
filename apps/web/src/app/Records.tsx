import type { ReactNode } from 'react'
import { Alert, Button, LinearProgress, MenuItem, Stack, TextField, Typography } from '@mui/material'
import { formatNumber, pageSize } from './presentation'

const maxOffset = 10000

export function Pager({ offset, more, onChange }: {
  offset: number, more: boolean, onChange: (offset: number) => void
}) {
  return (
    <Stack direction="row" sx={{ alignItems: 'center', justifyContent: 'space-between' }}>
      <Button disabled={!offset} onClick={() => onChange(offset - pageSize)}>Anterior</Button>
      <Typography variant="body2">Página {formatNumber(1 + offset / pageSize)}</Typography>
      <Button disabled={!more || offset >= maxOffset}
        onClick={() => onChange(offset + pageSize)}>Siguiente</Button>
    </Stack>
  )
}

export function StatusFilter<Status extends string>({ statuses, value, onChange }: {
  statuses: Record<Status, { label: string }>
  value: Status | ''
  onChange: (status: Status | '') => void
}) {
  return (
    <TextField select label="Estado" value={value} sx={{ maxWidth: { sm: 280 } }}
      slotProps={{ select: { displayEmpty: true }, inputLabel: { shrink: true } }}
      onChange={event => onChange(event.target.value as Status | '')}>
      <MenuItem value="">Todos los estados</MenuItem>
      {(Object.keys(statuses) as Status[]).map(status => (
        <MenuItem key={status} value={status}>{statuses[status].label}</MenuItem>
      ))}
    </TextField>
  )
}

/** One page of a list. It requests one record more than it shows to know if there is another page. */
export function Records<T>({ title, result, offset, onOffset, children }: {
  title: string
  result: { data?: T[], error?: string } | undefined
  offset: number
  onOffset: (offset: number) => void
  children: (record: T) => ReactNode
}) {
  return (
    <>
      {!result && <LinearProgress aria-label={`Cargando ${title.toLowerCase()}`} />}
      {result?.error && <Alert severity="error">{title} no disponibles. {result.error}</Alert>}
      {result?.data && (
        <>
          {result.data.length === 0 && (
            <Typography color="text.secondary">
              {offset ? 'No hay más registros en esta página.' : 'No se encontraron registros.'}
            </Typography>
          )}
          <Stack spacing={1}>{result.data.slice(0, pageSize).map(children)}</Stack>
          <Pager offset={offset} more={result.data.length > pageSize} onChange={onOffset} />
        </>
      )}
    </>
  )
}
