
import { useState } from 'react'
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  Container,
  Stack,
  TextField,
  Typography,
} from '@mui/material'
import Inventory2OutlinedIcon from '@mui/icons-material/Inventory2Outlined'

import { apiRequest } from './services/api'

type ConnectionStatus =
  | 'Not tested'
  | 'Connected'
  | 'Unavailable'

export default function App() {
  const [token, setToken] = useState('')
  const [loading, setLoading] = useState(false)

  const [catalogStatus, setCatalogStatus] =
    useState<ConnectionStatus>('Not tested')

  const [inventoryStatus, setInventoryStatus] =
    useState<ConnectionStatus>('Not tested')

  async function testConnection() {
    setLoading(true)

    try {
      const results = await Promise.allSettled([
        apiRequest<unknown>('catalog', '/products', {
          method: 'GET',
          token,
        }),

        apiRequest<unknown>('inventory', '/items', {
          method: 'GET',
          token,
        }),
      ])

      setCatalogStatus(
        results[0].status === 'fulfilled'
          ? 'Connected'
          : 'Unavailable',
      )

      setInventoryStatus(
        results[1].status === 'fulfilled'
          ? 'Connected'
          : 'Unavailable',
      )
    } finally {
      setToken('')
      setLoading(false)
    }
  }

  return (
    <Container maxWidth="sm">
      <Box sx={{ py: 8 }}>
        <Stack spacing={3}>
          <Stack
            direction="row"
            spacing={2}
            alignItems="center"
          >
            <Inventory2OutlinedIcon
              color="primary"
              sx={{ fontSize: 46 }}
            />

            <Box>
              <Typography variant="h4">
                StockFlow
              </Typography>

              <Typography color="text.secondary">
                Inventory Management Platform
              </Typography>
            </Box>
          </Stack>

          <Alert severity="info">
            Development connection test. Use a temporary
            authorized token.
          </Alert>

          <Card>
            <CardContent>
              <Stack spacing={3}>
                <Typography variant="h6">
                  Service Connection
                </Typography>

                <TextField
                  label="Temporary access token"
                  type="password"
                  value={token}
                  autoComplete="off"
                  onChange={(event) =>
                    setToken(event.target.value)
                  }
                  fullWidth
                />

                <Button
                  variant="contained"
                  disabled={!token.trim() || loading}
                  onClick={() => void testConnection()}
                >
                  {loading
                    ? 'Testing connection...'
                    : 'Test connection'}
                </Button>

                <Stack
                  direction="row"
                  justifyContent="space-between"
                  alignItems="center"
                >
                  <Typography>
                    Product Catalog
                  </Typography>

                  <Chip
                    label={catalogStatus}
                    color={
                      catalogStatus === 'Connected'
                        ? 'success'
                        : catalogStatus === 'Unavailable'
                          ? 'error'
                          : 'default'
                    }
                  />
                </Stack>

                <Stack
                  direction="row"
                  justifyContent="space-between"
                  alignItems="center"
                >
                  <Typography>
                    Inventory Management
                  </Typography>

                  <Chip
                    label={inventoryStatus}
                    color={
                      inventoryStatus === 'Connected'
                        ? 'success'
                        : inventoryStatus === 'Unavailable'
                          ? 'error'
                          : 'default'
                    }
                  />
                </Stack>
              </Stack>
            </CardContent>
          </Card>
        </Stack>
      </Box>
    </Container>
  )
}
