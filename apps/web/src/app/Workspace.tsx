
import { useCallback, useEffect, useRef, useState } from 'react'
import type { FormEvent } from 'react'

import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  CircularProgress,
  MenuItem,
  Paper,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material'

import DashboardOutlinedIcon from '@mui/icons-material/DashboardOutlined'
import Inventory2OutlinedIcon from '@mui/icons-material/Inventory2Outlined'
import WarehouseOutlinedIcon from '@mui/icons-material/WarehouseOutlined'
import SwapVertIcon from '@mui/icons-material/SwapVert'
import NotificationsOutlinedIcon from '@mui/icons-material/NotificationsOutlined'
import LogoutIcon from '@mui/icons-material/Logout'

import EventOutlinedIcon from '@mui/icons-material/EventOutlined'
import ReportProblemOutlinedIcon from '@mui/icons-material/ReportProblemOutlined'
import LocalShippingOutlinedIcon from '@mui/icons-material/LocalShippingOutlined'
import SettingsOutlinedIcon from '@mui/icons-material/SettingsOutlined'
import type { Session } from '@stockflow/api-client'
import Alerts from './Alerts'
import Expiration from './Expiration'
import Replenishment from './Replenishment'
import Settings from './Settings'
import { useLatest } from './requests'
import { errorMessage, formatNumber, localizeValidation, movementLabels, roleLabels } from './presentation'

import type {
  Product,
  ProductRequest,
  MovementRequest,
  MovementType,
  WorkspaceData,
  InventoryItem,
  Permission,
  Thresholds,
} from '../types/stockflow'

type Page =
  | 'Dashboard'
  | 'Products'
  | 'Inventory'
  | 'Stock Movements'
  | 'Low Stock'
  | 'Expiration'
  | 'Alerts'
  | 'Replenishment'
  | 'Settings'

interface Props {
  session: Session
  onLogout: () => void
}

const pageLabels: Record<Page, string> = {
  Dashboard: 'Panel principal',
  Products: 'Productos',
  Inventory: 'Inventario',
  'Stock Movements': 'Movimientos de inventario',
  'Low Stock': 'Stock bajo',
  Expiration: 'Caducidades',
  Alerts: 'Alertas',
  Replenishment: 'Reposición',
  Settings: 'Configuración',
}

// Used only while the thresholds of the tenant are unknown.
const fallbackThreshold = 10

// A page with several permissions shows the parts that the user can read.
const pagePermissions: Partial<Record<Page, Permission[]>> = {
  Expiration: ['expiration.read'],
  Alerts: ['alerts.read'],
  Replenishment: ['replenishment.read'],
  Settings: ['monitoring.read', 'notifications.read', 'replenishment.read'],
}

const navigation = [
  { page: 'Dashboard', icon: DashboardOutlinedIcon },
  { page: 'Products', icon: Inventory2OutlinedIcon },
  { page: 'Inventory', icon: WarehouseOutlinedIcon },
  { page: 'Stock Movements', icon: SwapVertIcon },
  { page: 'Low Stock', icon: NotificationsOutlinedIcon },
  { page: 'Alerts', icon: ReportProblemOutlinedIcon },
  { page: 'Replenishment', icon: LocalShippingOutlinedIcon },
  { page: 'Expiration', icon: EventOutlinedIcon },
  { page: 'Settings', icon: SettingsOutlinedIcon },
] as const

const noProducts: Product[] = []

// On a phone the SKU goes below the name, so the threshold and the status stay visible.
const skuColumn = { display: { xs: 'none', sm: 'table-cell' } }

const emptyProduct: ProductRequest = {
  sku: '',
  name: '',
  description: '',
  category: '',
}

export default function Workspace({
  session,
  onLogout,
}: Props) {
  const [page, setPage] = useState<Page>('Dashboard')
  const { token, api, profile, can } = session
  const { createProduct, updateProduct, registerMovement, loadWorkspace } = api
  const editCatalog = can('catalog.write')
  const moveStock = can('inventory.write')
  const readThresholds = can('monitoring.read')
  const sections = navigation.filter(item => pagePermissions[item.page]?.some(can) ?? true)
  const [data, setData] = useState<Partial<WorkspaceData>>({})
  const { products, inventory, movements, thresholds } = data
  const [revision, setRevision] = useState(0)
  const [busy, setBusy] = useState(true)
  const [error, setError] = useState('')
  const [success, setSuccess] = useState('')

  const [search, setSearch] = useState('')
  const [editingId, setEditingId] = useState<string | null>(null)
  const [product, setProduct] =
    useState<ProductRequest>(emptyProduct)

  const [selectedProduct, setSelectedProduct] = useState('')
  const [movementType, setMovementType] =
    useState<MovementType>('IN')
  const [quantity, setQuantity] = useState('1')

  const [alertUpdates, setAlertUpdates] = useState(0)
  const countAlerts = useCallback(() => api.alertSummary(token), [api, token])
  const openAlerts = useLatest(can('alerts.read') ? countAlerts : undefined,
    `${revision}-${alertUpdates}`, true)?.data?.open

  const setThresholds = useCallback((thresholds: Thresholds) => {
    setData(current => ({ ...current, thresholds }))
  }, [])

  const lock = useRef(false)

  // Reuse the identifier when retrying the same movement.
  const pendingMovement = useRef<MovementRequest | null>(null)

  useEffect(() => {
    let active = true
    loadWorkspace(token, readThresholds).then(result => {
      if (!active) return
      setData(result.data)
      if (result.error) setError(errorMessage(result.error))
      setBusy(false)
    })
    return () => { active = false }
  }, [loadWorkspace, token, readThresholds])

  useEffect(() => {
    function handleBack(event: Event) {
      const menu = document.querySelector('[role="listbox"]')
      if (menu) {
        event.preventDefault()
        menu.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
      } else if (document.querySelector('[role="dialog"]')) {
        event.preventDefault()
        document.querySelector('[role="dialog"]')?.dispatchEvent(
          new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }),
        )
      } else if (busy || page !== 'Dashboard') {
        event.preventDefault()
        if (busy) return
        if (page === 'Products' && editingId) {
          resetProduct()
        } else {
          setPage('Dashboard')
        }
        window.scrollTo(0, 0)
      }
    }
    window.addEventListener('stockflow:back', handleBack)
    return () => window.removeEventListener('stockflow:back', handleBack)
  }, [busy, editingId, page])

  const productsById = new Map(
    products?.map((item) => [item.id, item]),
  )

  const defaultThreshold = thresholds?.lowStockThreshold ?? fallbackThreshold
  const rules = new Map(
    thresholds?.rules.map((rule) => [rule.productId, rule.lowStockThreshold]),
  )

  function thresholdOf(productId: string) {
    return rules.get(productId) ?? defaultThreshold
  }

  const lowStock = (inventory ?? []).filter(
    (item) => item.quantity <= thresholdOf(item.productId),
  )

  const totalUnits = (inventory ?? []).reduce(
    (total, item) => total + item.quantity,
    0,
  )

  const filteredProducts = (products ?? []).filter((item) => {
    const query = search.trim().toLowerCase()

    return `${item.name} ${item.sku} ${item.category ?? ''}`
      .toLowerCase()
      .includes(query)
  })

  // Parts that fail to load keep their previous data.
  async function reload() {
    const result = await loadWorkspace(token, readThresholds)
    setData(current => ({ ...current, ...result.data }))
    if (result.error) throw result.error
  }

  async function refresh() {
    if (lock.current) return

    lock.current = true
    setBusy(true)
    setError('')
    setSuccess('')

    try {
      await reload()
      setSuccess('Datos actualizados.')
    } catch (exception) {
      setError(errorMessage(exception))
    } finally {
      setRevision(value => value + 1)
      lock.current = false
      setBusy(false)
    }
  }

  async function executeMutation(
    action: () => Promise<void>,
    message: string,
  ) {
    if (lock.current) return

    lock.current = true
    setBusy(true)
    setError('')
    setSuccess('')

    try {
      await action()
      setSuccess(message)

      try {
        await reload()
      } catch (exception) {
        setError(
          'La operación se completó, pero no se pudieron actualizar los datos. ' +
          errorMessage(exception),
        )
      }
    } catch (exception) {
      setError(errorMessage(exception))
    } finally {
      lock.current = false
      setBusy(false)
    }
  }

  function editProduct(item: Product) {
    setEditingId(item.id)

    setProduct({
      sku: item.sku,
      name: item.name,
      description: item.description ?? '',
      category: item.category ?? '',
    })

    setPage('Products')
    window.scrollTo(0, 0)
  }

  function resetProduct() {
    setEditingId(null)
    setProduct({ ...emptyProduct })
  }

  function saveProduct(event: FormEvent) {
    event.preventDefault()

    const body = {
      sku: product.sku.trim(),
      name: product.name.trim(),
      description: product.description.trim(),
      category: product.category.trim(),
    }

    if (!body.sku || !body.name || !body.category) {
      setError('Ingresa el SKU, el nombre y la categoría del producto.')
      return
    }

    void executeMutation(async () => {
      if (editingId) {
        await updateProduct(token, editingId, body)
      } else {
        await createProduct(token, body)
      }

      resetProduct()
    }, editingId ? 'Producto actualizado.' : 'Producto creado.')
  }

  function saveMovement(event: FormEvent) {
    event.preventDefault()

    const units = Number(quantity)

    if (
      !selectedProduct ||
      !Number.isSafeInteger(units) ||
      units <= 0
    ) {
      setError('Selecciona un producto e ingresa una cantidad entera mayor que cero.')
      return
    }

    const previous = pendingMovement.current

    const sameMovement =
      previous &&
      previous.productId === selectedProduct &&
      previous.type === movementType &&
      previous.quantity === units

    const body: MovementRequest = sameMovement
      ? previous
      : {
          movementId: crypto.randomUUID(),
          productId: selectedProduct,
          type: movementType,
          quantity: units,
        }

    pendingMovement.current = body

    void executeMutation(async () => {
      await registerMovement(token, body)

      pendingMovement.current = null
      setQuantity('1')
    }, 'Movimiento de inventario registrado.')
  }

  function prepareEntry(productId: string, units: number) {
    setSelectedProduct(productId)
    setMovementType('IN')
    setQuantity(String(units))
    setSuccess('')
    setPage('Stock Movements')
    window.scrollTo(0, 0)
  }

  function navigationLabel(item: Page) {
    if (item === 'Alerts' && openAlerts) return `${pageLabels.Alerts} (${formatNumber(openAlerts)})`
    return pageLabels[item]
  }

  function productName(productId: string) {
    return productsById.get(productId)?.name ?? productId
  }

  function stockStatus({ productId, quantity: stock }: InventoryItem) {
    if (stock === 0) {
      return <Chip label="Sin stock" color="error" size="small" />
    }

    if (stock <= thresholdOf(productId)) {
      return <Chip label="Stock bajo" color="warning" size="small" />
    }

    return <Chip label="En stock" color="success" size="small" />
  }

  function inventoryTable(items: InventoryItem[]) {
    return (
      <TableContainer component={Paper} variant="outlined">
        <Table size="small" sx={{ '&&': { minWidth: { xs: 0, sm: 480 } } }}>
          <TableHead>
            <TableRow>
              <TableCell>Producto</TableCell>
              <TableCell sx={skuColumn}>SKU</TableCell>
              <TableCell align="right">Cantidad</TableCell>
              <TableCell align="right">Umbral</TableCell>
              <TableCell>Estado</TableCell>
            </TableRow>
          </TableHead>

          <TableBody>
            {items.length === 0 && (
              <TableRow>
                <TableCell colSpan={5}>
                  No se encontraron registros de inventario.
                </TableCell>
              </TableRow>
            )}

            {items.map((item) => (
              <TableRow key={item.productId}>
                <TableCell sx={{ minWidth: 130 }}>
                  {productName(item.productId)}
                  <Typography variant="body2" color="text.secondary" sx={{ display: { sm: 'none' } }}>
                    {productsById.get(item.productId)?.sku}
                  </Typography>
                </TableCell>

                <TableCell sx={skuColumn}>
                  {productsById.get(item.productId)?.sku ?? '—'}
                </TableCell>

                <TableCell align="right">
                  {formatNumber(item.quantity)}
                </TableCell>

                <TableCell align="right">
                  {formatNumber(thresholdOf(item.productId))}
                </TableCell>

                <TableCell>
                  {stockStatus(item)}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
    )
  }

  return (
    <Box
      sx={{
        minHeight: '100vh',
        display: 'flex',
        flexDirection: { xs: 'column', md: 'row' },
        '& .MuiButton-root': { minHeight: { xs: 48, md: 'auto' } },
        '& .MuiTable-root': { minWidth: 480 },
        '& .MuiTableCell-root': { px: { xs: 1, md: 2 }, overflowWrap: 'anywhere' },
        '& .MuiTableCell-head, & .MuiTableCell-alignRight': { whiteSpace: 'nowrap' },
        '& .MuiTableContainer-root': { maxWidth: '100%', overflowX: 'auto' },
      }}
    >
      <Box
        component="nav"
        sx={{
          width: { xs: '100%', md: 245 },
          flexShrink: 0,
          bgcolor: '#14243B',
          '& .MuiButton-root': {
            minHeight: { xs: 48, md: 40 },
            justifyContent: 'flex-start',
            textAlign: 'left',
            lineHeight: 1.4,
            color: 'white',
          },
          '& .MuiButton-startIcon': {
            flexShrink: 0, width: 22, justifyContent: 'center', mr: 1.25,
          },
          color: 'white',
          p: { xs: 1.5, md: 2 },
        }}
      >
        <Box sx={{
          display: 'grid',
          gridTemplateColumns: { xs: 'minmax(0, 1fr) auto', md: 'minmax(0, 1fr)' },
          alignItems: 'center',
          rowGap: { xs: 1, md: 3 },
        }}>
          <Typography variant="h5">
            StockFlow
          </Typography>

          <Typography
            variant="overline"
            sx={{ color: '#CBD5E1', display: { xs: 'none', md: 'block' } }}
          >
            {roleLabels[profile.role]}
          </Typography>

          <TextField
            select
            value={page}
            onChange={(event) => setPage(event.target.value as Page)}
            slotProps={{ select: { SelectDisplayProps: { 'aria-label': 'Sección de la aplicación' } } }}
            sx={{
              gridColumn: '1 / -1',
              display: { xs: 'flex', md: 'none' },
              bgcolor: 'white',
              borderRadius: 1,
              '& .MuiSelect-select': { py: 1.5 },
            }}
          >
            {sections.map(({ page: label, icon: Icon }) => (
              <MenuItem key={label} value={label} sx={{ minHeight: 48 }}>
                <Icon sx={{ mr: 1, verticalAlign: 'middle' }} />
                {navigationLabel(label)}
              </MenuItem>
            ))}
          </TextField>

          <Stack
            sx={{ display: { xs: 'none', md: 'flex' } }}
            spacing={1}
            useFlexGap
          >
            {sections.map((item) => {
              const Icon = item.icon

              return (
                <Button
                  key={item.page}
                  startIcon={<Icon />}
                  onClick={() => setPage(item.page)}
                  sx={{
                    bgcolor:
                      page === item.page
                        ? '#254774'
                        : 'transparent',
                  }}
                >
                  {item.page === 'Stock Movements' ? 'Movimientos' : navigationLabel(item.page)}
                </Button>
              )
            })}
          </Stack>

          <Button
            startIcon={<LogoutIcon />}
            onClick={onLogout}
            sx={{
              gridRow: { xs: 1, md: 'auto' },
              gridColumn: { xs: 2, md: 'auto' },
            }}
          >
            Cerrar sesión
          </Button>
        </Box>
      </Box>

      <Box
        component="main"
        sx={{
          flex: 1,
          minWidth: 0,
          p: { xs: 2, md: 4 },
        }}
      >
        <Stack spacing={3}>
          <Stack
            direction="row"
            sx={{
              justifyContent: 'space-between',
              alignItems: 'center',
              gap: 1.5,
            }}
          >
            <Box sx={{ minWidth: 0, overflowWrap: 'anywhere' }}>
              <Typography variant="h4" sx={{
                fontSize: { xs: '1.4375rem', sm: '1.75rem', md: '2.125rem' },
                textWrap: 'balance',
              }}>
                {pageLabels[page]}
              </Typography>

              <Typography color="text.secondary" sx={{ display: { xs: 'none', md: 'block' } }}>
                {profile.displayName} · {roleLabels[profile.role]}
              </Typography>
            </Box>

            <Button
              variant="outlined"
              disabled={busy}
              sx={{ flexShrink: 0 }}
              onClick={() => void refresh()}
            >
              Actualizar
            </Button>
          </Stack>

          {busy && (
            <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
              <CircularProgress size={20} aria-label="Procesando solicitud" />
              <Typography>Procesando solicitud…</Typography>
            </Stack>
          )}

          {error && (
            <Alert severity="error" onClose={() => setError('')}>
              {error}
            </Alert>
          )}

          {success && (
            <Alert severity="success" onClose={() => setSuccess('')}>
              {success}
            </Alert>
          )}

          {page === 'Expiration' && can('expiration.read') && (
            <Expiration session={session} products={products ?? noProducts} revision={revision} />
          )}

          {page === 'Alerts' && (
            <Alerts session={session} productName={productName} revision={revision}
              onChanged={() => setAlertUpdates(value => value + 1)} />
          )}

          {page === 'Replenishment' && (
            <Replenishment session={session} products={products ?? noProducts} revision={revision}
              onEntry={prepareEntry} />
          )}

          {page === 'Settings' && (
            <Settings session={session} products={products ?? noProducts} revision={revision}
              onThresholds={setThresholds} />
          )}

          {products && inventory && movements && page === 'Dashboard' && (
            <>
              <Box
                sx={{
                  display: 'grid',
                  gridTemplateColumns: {
                    xs: 'repeat(2, minmax(0, 1fr))',
                    lg: 'repeat(4, minmax(0, 1fr))',
                  },
                  gap: 2,
                }}
              >
                {[
                  ['Productos registrados', formatNumber(products.length)],
                  ['Unidades en stock', formatNumber(totalUnits)],
                  ['Productos con stock bajo', formatNumber(lowStock.length)],
                  ['Movimientos recientes (hasta 100)', formatNumber(movements.length)],
                ].map(([label, value]) => (
                  <Card key={label}>
                    <CardContent sx={{
                      height: '100%', display: 'flex', flexDirection: 'column',
                      justifyContent: 'space-between', overflowWrap: 'anywhere',
                    }}>
                      <Typography color="text.secondary">
                        {label}
                      </Typography>

                      <Typography variant="h4" color="primary" sx={{ fontSize: { xs: '1.625rem', sm: '2.125rem' } }}>
                        {value}
                      </Typography>
                    </CardContent>
                  </Card>
                ))}
              </Box>

              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={1} useFlexGap sx={{ flexWrap: 'wrap' }}>
                {editCatalog && <Button
                  variant="contained"
                  onClick={() => {
                    resetProduct()
                    setPage('Products')
                  }}
                >
                  Nuevo producto
                </Button>}

                {moveStock && <Button
                  variant="outlined"
                  onClick={() => {
                    setMovementType('IN')
                    setPage('Stock Movements')
                  }}
                >
                  Entrada de inventario
                </Button>}

                {moveStock && <Button
                  variant="outlined"
                  onClick={() => {
                    setMovementType('OUT')
                    setPage('Stock Movements')
                  }}
                >
                  Salida de inventario
                </Button>}
              </Stack>

              <Typography variant="h6">
                Resumen del inventario
              </Typography>

              {inventoryTable(inventory)}
            </>
          )}

          {products && page === 'Products' && (
            <>
              {editCatalog && <Card>
                <CardContent>
                  <Box component="form" onInvalid={localizeValidation} onSubmit={saveProduct}>
                    <Stack spacing={2}>
                      <Typography variant="h6">
                        {editingId ? 'Editar producto' : 'Nuevo producto'}
                      </Typography>

                      <TextField
                        label="SKU"
                        required
                        disabled={busy}
                        value={product.sku}
                        onChange={(event) =>
                          setProduct({
                            ...product,
                            sku: event.target.value,
                          })
                        }
                      />

                      <TextField
                        label="Nombre del producto"
                        required
                        disabled={busy}
                        value={product.name}
                        onChange={(event) =>
                          setProduct({
                            ...product,
                            name: event.target.value,
                          })
                        }
                      />

                      <TextField
                        label="Categoría"
                        required
                        disabled={busy}
                        value={product.category}
                        onChange={(event) =>
                          setProduct({
                            ...product,
                            category: event.target.value,
                          })
                        }
                      />

                      <TextField
                        label="Descripción"
                        multiline
                        minRows={2}
                        disabled={busy}
                        value={product.description}
                        onChange={(event) =>
                          setProduct({
                            ...product,
                            description: event.target.value,
                          })
                        }
                      />

                      <Stack direction="row" spacing={1.5} useFlexGap sx={{ flexWrap: 'wrap' }}>
                        <Button
                          type="submit"
                          variant="contained"
                          disabled={busy}
                        >
                          {editingId ? 'Actualizar producto' : 'Crear producto'}
                        </Button>

                        {editingId && (
                          <Button
                            disabled={busy}
                            onClick={resetProduct}
                          >
                            Cancelar
                          </Button>
                        )}
                      </Stack>
                    </Stack>
                  </Box>
                </CardContent>
              </Card>}

              <TextField
                label="Buscar productos"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
              />

              <TableContainer component={Paper} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>SKU</TableCell>
                      <TableCell>Nombre</TableCell>
                      <TableCell>Categoría</TableCell>
                      {editCatalog && <TableCell>Acción</TableCell>}
                    </TableRow>
                  </TableHead>

                  <TableBody>
                    {filteredProducts.length === 0 && (
                      <TableRow>
                        <TableCell colSpan={4}>
                          No se encontraron productos.
                        </TableCell>
                      </TableRow>
                    )}

                    {filteredProducts.map((item) => (
                      <TableRow key={item.id}>
                        <TableCell>{item.sku}</TableCell>
                        <TableCell>{item.name}</TableCell>
                        <TableCell>{item.category ?? '—'}</TableCell>
                        {editCatalog && <TableCell>
                          <Button
                            size="small"
                            disabled={busy}
                            onClick={() => editProduct(item)}
                          >
                            Editar
                          </Button>
                        </TableCell>}
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </>
          )}

          {inventory && page === 'Inventory' && (
            inventoryTable(inventory)
          )}

          {movements && page === 'Stock Movements' && (
            <>
              {moveStock && <Card>
                <CardContent>
                  <Box component="form" onInvalid={localizeValidation} onSubmit={saveMovement}>
                    <Stack spacing={2}>
                      <Typography variant="h6">
                        Registrar movimiento de inventario
                      </Typography>

                      <TextField
                        select
                        label="Producto"
                        value={selectedProduct}
                        required
                        disabled={busy}
                        onChange={(event) =>
                          setSelectedProduct(event.target.value)
                        }
                      >
                        <MenuItem value="">
                          Selecciona un producto
                        </MenuItem>

                        {(products ?? [])
                          .filter((item) => item.active !== false)
                          .map((item) => (
                            <MenuItem key={item.id} value={item.id}
                              sx={{ whiteSpace: 'normal', overflowWrap: 'anywhere' }}>
                              {item.name} — {item.sku}
                            </MenuItem>
                          ))}
                      </TextField>

                      <TextField
                        select
                        label="Tipo de movimiento"
                        value={movementType}
                        disabled={busy}
                        onChange={(event) =>
                          setMovementType(
                            event.target.value as MovementType,
                          )
                        }
                      >
                        <MenuItem value="IN">
                          {movementLabels.IN}
                        </MenuItem>

                        <MenuItem value="OUT">
                          {movementLabels.OUT}
                        </MenuItem>
                      </TextField>

                      <TextField
                        label="Cantidad"
                        type="number"
                        slotProps={{ htmlInput: { inputMode: 'numeric', min: 1, step: 1 } }}
                        value={quantity}
                        required
                        disabled={busy}
                        onChange={(event) => setQuantity(event.target.value)}
                      />

                      <Button
                        type="submit"
                        variant="contained"
                        disabled={busy}
                      >
                        Registrar movimiento
                      </Button>
                    </Stack>
                  </Box>
                </CardContent>
              </Card>}

              <Typography variant="h6">
                Historial de movimientos
              </Typography>

              <TableContainer component={Paper} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>Producto</TableCell>
                      <TableCell>Tipo</TableCell>
                      <TableCell align="right">Cantidad</TableCell>
                      <TableCell align="right">Saldo final</TableCell>
                    </TableRow>
                  </TableHead>

                  <TableBody>
                    {movements.length === 0 && (
                      <TableRow>
                        <TableCell colSpan={4}>
                          No se han registrado movimientos.
                        </TableCell>
                      </TableRow>
                    )}

                    {movements.map((item) => (
                      <TableRow key={item.movementId}>
                        <TableCell>
                          {productName(item.productId)}
                        </TableCell>

                        <TableCell>
                          <Chip
                            size="small"
                            label={movementLabels[item.type]}
                            color={item.type === 'IN' ? 'success' : 'warning'}
                          />
                        </TableCell>

                        <TableCell align="right">
                          {formatNumber(item.quantity)}
                        </TableCell>

                        <TableCell align="right">
                          {item.quantityAfter == null ? '—' : formatNumber(item.quantityAfter)}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </>
          )}

          {inventory && page === 'Low Stock' && (
            <>
              {thresholds ? (
                <Alert severity="info">
                  Un producto tiene stock bajo cuando su cantidad es igual o menor que su umbral.
                  El umbral predeterminado es de {formatNumber(defaultThreshold)} unidades.
                </Alert>
              ) : (
                <Alert severity="warning">
                  No se pudieron cargar los umbrales configurados. Se usa un umbral
                  de {formatNumber(fallbackThreshold)} unidades para todos los productos.
                </Alert>
              )}

              {inventoryTable(lowStock)}
            </>
          )}
        </Stack>
      </Box>
    </Box>
  )
}
