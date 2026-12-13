
import { useEffect, useRef, useState } from 'react'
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

import {
  createProduct,
  updateProduct,
  registerMovement,
  loadWorkspace,
} from '../services/stockflow'

import {
  LOW_STOCK_THRESHOLD,
} from '../types/stockflow'

import type {
  Product,
  ProductRequest,
  MovementRequest,
  MovementType,
  WorkspaceData,
  InventoryItem,
} from '../types/stockflow'

type Page =
  | 'Dashboard'
  | 'Products'
  | 'Inventory'
  | 'Stock Movements'
  | 'Low Stock'

interface Props {
  token: string
  initialData: WorkspaceData
  onLogout: () => void
}

const navigation = [
  { page: 'Dashboard', icon: DashboardOutlinedIcon },
  { page: 'Products', icon: Inventory2OutlinedIcon },
  { page: 'Inventory', icon: WarehouseOutlinedIcon },
  { page: 'Stock Movements', icon: SwapVertIcon },
  { page: 'Low Stock', icon: NotificationsOutlinedIcon },
] as const

const emptyProduct: ProductRequest = {
  sku: '',
  name: '',
  description: '',
  category: '',
}

function errorMessage(error: unknown): string {
  return error instanceof Error
    ? error.message
    : 'An unexpected error occurred.'
}

export default function Workspace({
  token,
  initialData,
  onLogout,
}: Props) {
  const [page, setPage] = useState<Page>('Dashboard')
  const [data, setData] = useState(initialData)

  const [busy, setBusy] = useState(false)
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

  const lock = useRef(false)

  // Reuse the identifier when retrying the same movement.
  const pendingMovement = useRef<MovementRequest | null>(null)

  useEffect(() => {
    function handleBack(event: Event) {
      const menu = document.querySelector('[role="listbox"]')
      if (menu) {
        event.preventDefault()
        menu.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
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
    data.products.map((item) => [item.id, item]),
  )

  const lowStock = data.inventory.filter(
    (item) => item.quantity <= LOW_STOCK_THRESHOLD,
  )

  const totalUnits = data.inventory.reduce(
    (total, item) => total + item.quantity,
    0,
  )

  const filteredProducts = data.products.filter((item) => {
    const query = search.trim().toLowerCase()

    return `${item.name} ${item.sku} ${item.category ?? ''}`
      .toLowerCase()
      .includes(query)
  })

  async function refresh() {
    if (lock.current) return

    lock.current = true
    setBusy(true)
    setError('')
    setSuccess('')

    try {
      setData(await loadWorkspace(token))
      setSuccess('Workspace refreshed.')
    } catch (exception) {
      setError(errorMessage(exception))
    } finally {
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
        setData(await loadWorkspace(token))
      } catch (exception) {
        setError(
          'The operation succeeded, but data could not be refreshed. ' +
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
      setError('SKU, name and category are required.')
      return
    }

    void executeMutation(async () => {
      if (editingId) {
        await updateProduct(token, editingId, body)
      } else {
        await createProduct(token, body)
      }

      resetProduct()
    }, editingId ? 'Product updated.' : 'Product created.')
  }

  function saveMovement(event: FormEvent) {
    event.preventDefault()

    const units = Number(quantity)

    if (
      !selectedProduct ||
      !Number.isSafeInteger(units) ||
      units <= 0
    ) {
      setError('Select a product and enter a positive integer.')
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
    }, 'Stock movement registered.')
  }

  function productName(productId: string) {
    return productsById.get(productId)?.name ?? productId
  }

  function stockStatus(stock: number) {
    if (stock === 0) {
      return <Chip label="Out of Stock" color="error" size="small" />
    }

    if (stock <= LOW_STOCK_THRESHOLD) {
      return <Chip label="Low Stock" color="warning" size="small" />
    }

    return <Chip label="In Stock" color="success" size="small" />
  }

  function inventoryTable(items: InventoryItem[]) {
    return (
      <TableContainer component={Paper} variant="outlined">
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>Product</TableCell>
              <TableCell>SKU</TableCell>
              <TableCell align="right">Quantity</TableCell>
              <TableCell>Status</TableCell>
            </TableRow>
          </TableHead>

          <TableBody>
            {items.length === 0 && (
              <TableRow>
                <TableCell colSpan={4}>
                  No inventory records found.
                </TableCell>
              </TableRow>
            )}

            {items.map((item) => (
              <TableRow key={item.productId}>
                <TableCell>{productName(item.productId)}</TableCell>

                <TableCell>
                  {productsById.get(item.productId)?.sku ?? '—'}
                </TableCell>

                <TableCell align="right">
                  {item.quantity}
                </TableCell>

                <TableCell>
                  {stockStatus(item.quantity)}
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
        '& .MuiTableCell-root': { px: { xs: 1, md: 2 } },
        '& .MuiTableContainer-root': { maxWidth: '100%', overflowX: 'auto' },
      }}
    >
      <Box
        component="nav"
        sx={{
          width: { xs: '100%', md: 245 },
          flexShrink: 0,
          bgcolor: '#14243B',
          color: 'white',
          p: { xs: 1.5, md: 2 },
        }}
      >
        <Box sx={{
          display: 'grid',
          gridTemplateColumns: { xs: '1fr auto', md: '1fr' },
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
            WORKSPACE
          </Typography>

          <TextField
            select
            value={page}
            onChange={(event) => setPage(event.target.value as Page)}
            slotProps={{ select: { SelectDisplayProps: { 'aria-label': 'Workspace section' } } }}
            sx={{
              gridColumn: '1 / -1',
              display: { xs: 'flex', md: 'none' },
              bgcolor: 'white',
              borderRadius: 1,
              '& .MuiSelect-select': { py: 1.5 },
            }}
          >
            {navigation.map(({ page: label, icon: Icon }) => (
              <MenuItem key={label} value={label} sx={{ minHeight: 48 }}>
                <Icon sx={{ mr: 1, verticalAlign: 'middle' }} />
                {label}
              </MenuItem>
            ))}
          </TextField>

          <Stack
            sx={{ display: { xs: 'none', md: 'flex' } }}
            spacing={1}
            useFlexGap
          >
            {navigation.map((item) => {
              const Icon = item.icon

              return (
                <Button
                  key={item.page}
                  startIcon={<Icon />}
                  onClick={() => setPage(item.page)}
                  sx={{
                    justifyContent: 'flex-start',
                    color: 'white',
                    bgcolor:
                      page === item.page
                        ? '#254774'
                        : 'transparent',
                  }}
                >
                  {item.page}
                </Button>
              )
            })}
          </Stack>

          <Button
            startIcon={<LogoutIcon />}
            onClick={onLogout}
            disabled={busy}
            sx={{
              gridRow: { xs: 1, md: 'auto' },
              gridColumn: { xs: 2, md: 'auto' },
              justifyContent: 'flex-start',
              color: 'white',
            }}
          >
            Sign out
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
            }}
          >
            <Box>
              <Typography variant="h4" sx={{ fontSize: { xs: 23, md: '2.125rem' } }}>
                {page}
              </Typography>

              <Typography color="text.secondary" sx={{ display: { xs: 'none', md: 'block' } }}>
                Inventory Management Workspace
              </Typography>
            </Box>

            <Button
              variant="outlined"
              disabled={busy}
              onClick={() => void refresh()}
            >
              Refresh
            </Button>
          </Stack>

          {busy && (
            <Stack direction="row" spacing={2} sx={{ alignItems: 'center' }}>
              <CircularProgress size={20} />
              <Typography>Processing request...</Typography>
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

          {page === 'Dashboard' && (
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
                  ['Loaded Products', data.products.length],
                  ['Reported Units', totalUnits],
                  ['Low Stock Items', lowStock.length],
                  ['Loaded Movements', data.movements.length],
                ].map(([label, value]) => (
                  <Card key={label}>
                    <CardContent>
                      <Typography color="text.secondary">
                        {label}
                      </Typography>

                      <Typography variant="h4" color="primary">
                        {value}
                      </Typography>
                    </CardContent>
                  </Card>
                ))}
              </Box>

              <Stack direction="row" spacing={1} useFlexGap sx={{ flexWrap: 'wrap' }}>
                <Button
                  variant="contained"
                  onClick={() => {
                    resetProduct()
                    setPage('Products')
                  }}
                >
                  New Product
                </Button>

                <Button
                  variant="outlined"
                  onClick={() => {
                    setMovementType('IN')
                    setPage('Stock Movements')
                  }}
                >
                  Stock Entry
                </Button>

                <Button
                  variant="outlined"
                  onClick={() => {
                    setMovementType('OUT')
                    setPage('Stock Movements')
                  }}
                >
                  Stock Withdrawal
                </Button>
              </Stack>

              <Typography variant="h6">
                Inventory Overview
              </Typography>

              {inventoryTable(data.inventory)}
            </>
          )}

          {page === 'Products' && (
            <>
              <Card>
                <CardContent>
                  <Box component="form" onSubmit={saveProduct}>
                    <Stack spacing={2}>
                      <Typography variant="h6">
                        {editingId ? 'Edit Product' : 'New Product'}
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
                        label="Product Name"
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
                        label="Category"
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
                        label="Description"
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

                      <Stack direction="row" spacing={2}>
                        <Button
                          type="submit"
                          variant="contained"
                          disabled={busy}
                        >
                          {editingId ? 'Update Product' : 'Create Product'}
                        </Button>

                        {editingId && (
                          <Button
                            disabled={busy}
                            onClick={resetProduct}
                          >
                            Cancel
                          </Button>
                        )}
                      </Stack>
                    </Stack>
                  </Box>
                </CardContent>
              </Card>

              <TextField
                label="Search products"
                value={search}
                onChange={(event) => setSearch(event.target.value)}
              />

              <TableContainer component={Paper} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>SKU</TableCell>
                      <TableCell>Name</TableCell>
                      <TableCell>Category</TableCell>
                      <TableCell>Action</TableCell>
                    </TableRow>
                  </TableHead>

                  <TableBody>
                    {filteredProducts.length === 0 && (
                      <TableRow>
                        <TableCell colSpan={4}>
                          No products found.
                        </TableCell>
                      </TableRow>
                    )}

                    {filteredProducts.map((item) => (
                      <TableRow key={item.id}>
                        <TableCell>{item.sku}</TableCell>
                        <TableCell>{item.name}</TableCell>
                        <TableCell>{item.category ?? '—'}</TableCell>
                        <TableCell>
                          <Button
                            size="small"
                            disabled={busy}
                            onClick={() => editProduct(item)}
                          >
                            Edit
                          </Button>
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </>
          )}

          {page === 'Inventory' && (
            inventoryTable(data.inventory)
          )}

          {page === 'Stock Movements' && (
            <>
              <Card>
                <CardContent>
                  <Box component="form" onSubmit={saveMovement}>
                    <Stack spacing={2}>
                      <Typography variant="h6">
                        Register Stock Movement
                      </Typography>

                      <TextField
                        select
                        label="Product"
                        value={selectedProduct}
                        required
                        disabled={busy}
                        onChange={(event) =>
                          setSelectedProduct(event.target.value)
                        }
                      >
                        <MenuItem value="">
                          Select a product
                        </MenuItem>

                        {data.products
                          .filter((item) => item.active !== false)
                          .map((item) => (
                            <MenuItem key={item.id} value={item.id}>
                              {item.name} — {item.sku}
                            </MenuItem>
                          ))}
                      </TextField>

                      <TextField
                        select
                        label="Movement Type"
                        value={movementType}
                        disabled={busy}
                        onChange={(event) =>
                          setMovementType(
                            event.target.value as MovementType,
                          )
                        }
                      >
                        <MenuItem value="IN">
                          Stock Entry (IN)
                        </MenuItem>

                        <MenuItem value="OUT">
                          Stock Withdrawal (OUT)
                        </MenuItem>
                      </TextField>

                      <TextField
                        label="Quantity"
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
                        Register Movement
                      </Button>
                    </Stack>
                  </Box>
                </CardContent>
              </Card>

              <Typography variant="h6">
                Movement History
              </Typography>

              <TableContainer component={Paper} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>Product</TableCell>
                      <TableCell>Type</TableCell>
                      <TableCell align="right">Quantity</TableCell>
                      <TableCell align="right">Balance After</TableCell>
                    </TableRow>
                  </TableHead>

                  <TableBody>
                    {data.movements.length === 0 && (
                      <TableRow>
                        <TableCell colSpan={4}>
                          No movements registered.
                        </TableCell>
                      </TableRow>
                    )}

                    {data.movements.map((item) => (
                      <TableRow key={item.movementId}>
                        <TableCell>
                          {productName(item.productId)}
                        </TableCell>

                        <TableCell>
                          <Chip
                            size="small"
                            label={item.type}
                            color={item.type === 'IN' ? 'success' : 'warning'}
                          />
                        </TableCell>

                        <TableCell align="right">
                          {item.quantity}
                        </TableCell>

                        <TableCell align="right">
                          {item.quantityAfter ?? '—'}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </>
          )}

          {page === 'Low Stock' && (
            <>
              <Alert severity="info">
                Monitoring threshold: {LOW_STOCK_THRESHOLD} units.
                Notifications are handled by the n8n workflow.
              </Alert>

              {inventoryTable(lowStock)}
            </>
          )}
        </Stack>
      </Box>
    </Box>
  )
}
