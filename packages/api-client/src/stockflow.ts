import { createApiRequest } from './api.ts'

import type {
  LoginRequest, RegistrationRequest, LoginResponse, UserProfile,
  ProductBatch, BatchRegistration, BatchUpdate, BatchFilters,
  ExpirationSettings, ExpirationSummary,
  Product,
  ProductRequest,
  InventoryItem,
  MovementRequest,
  StockMovement,
  WorkspaceData,
} from '@stockflow/types'

function readList(value: unknown): unknown[] {
  if (Array.isArray(value)) {
    return value
  }

  if (value && typeof value === 'object') {
    const object = value as Record<string, unknown>

    for (const key of ['items', 'content', 'data', 'products']) {
      if (Array.isArray(object[key])) {
        return object[key]
      }
    }
  }

  throw new Error('Unexpected API collection format.')
}

function isProduct(value: unknown): value is Product {
  if (!value || typeof value !== 'object') {
    return false
  }

  const item = value as Record<string, unknown>

  return (
    typeof item.id === 'string' &&
    typeof item.sku === 'string' &&
    typeof item.name === 'string'
  )
}

function isInventoryItem(
  value: unknown,
): value is InventoryItem {
  if (!value || typeof value !== 'object') {
    return false
  }

  const item = value as Record<string, unknown>

  return (
    typeof item.productId === 'string' &&
    typeof item.quantity === 'number' &&
    Number.isFinite(item.quantity)
  )
}

function isMovement(
  value: unknown,
): value is StockMovement {
  if (!value || typeof value !== 'object') {
    return false
  }

  const item = value as Record<string, unknown>

  return (
    typeof item.movementId === 'string' &&
    typeof item.productId === 'string' &&
    (item.type === 'IN' || item.type === 'OUT') &&
    typeof item.quantity === 'number'
  )
}

export function createStockFlowClient(baseUrl = '', fetcher?: typeof fetch) {
  const apiRequest = createApiRequest(baseUrl, fetcher)

  function register({ displayName, email, password }: RegistrationRequest) {
    return apiRequest<UserProfile>('identity', '/register', {
      method: 'POST', body: { displayName, email, password },
    })
  }

  function login({ email, password }: LoginRequest) {
    return apiRequest<LoginResponse>('identity', '/login', {
      method: 'POST', body: { email, password },
    })
  }

  function getProfile(token: string, signal?: AbortSignal) {
    return apiRequest<UserProfile>('identity', '/me', { token, signal })
  }

  function listBatches(token: string, filters: BatchFilters = {}) {
    const { productId, status, limit = 20, offset = 0 } = filters
    const query = new URLSearchParams({ limit: String(limit), offset: String(offset) })
    if (productId) query.set('productId', productId)
    if (status) query.set('status', status)
    return apiRequest<ProductBatch[]>('expiration', `/batches?${query}`, { token })
  }

  function getBatch(token: string, id: string) {
    return apiRequest<ProductBatch>('expiration', `/batches/${encodeURIComponent(id)}`, { token })
  }

  function registerBatch(token: string, { productId, batchCode, manufacturedOn, expiresOn }: BatchRegistration) {
    return apiRequest<ProductBatch>('expiration', '/batches', {
      token, method: 'POST', body: { productId, batchCode, manufacturedOn, expiresOn },
    })
  }

  function updateBatch(token: string, id: string, { batchCode, manufacturedOn, expiresOn }: BatchUpdate) {
    return apiRequest<ProductBatch>('expiration', `/batches/${encodeURIComponent(id)}`, {
      token, method: 'PUT', body: { batchCode, manufacturedOn, expiresOn },
    })
  }

  function closeBatch(token: string, id: string) {
    return apiRequest<ProductBatch>('expiration', `/batches/${encodeURIComponent(id)}/close`, {
      token, method: 'POST', body: {},
    })
  }

  function expirationSummary(token: string) {
    return apiRequest<ExpirationSummary>('expiration', '/summary', { token })
  }

  function getExpirationSettings(token: string) {
    return apiRequest<ExpirationSettings>('expiration', '/settings', { token })
  }

  function updateExpirationSettings(token: string, { warningDays }: ExpirationSettings) {
    return apiRequest<ExpirationSettings>('expiration', '/settings', {
      token, method: 'PUT', body: { warningDays },
    })
  }

  async function listProducts(
    token: string,
  ): Promise<Product[]> {
    const products: Product[] = []
    const identifiers = new Set<string>()
    const limit = 20

    for (let offset = 0; offset < 2000; offset += limit) {
      const response = await apiRequest<unknown>(
        'catalog',
        `/products?limit=${limit}&offset=${offset}`,
        { token },
      )

      const page = readList(response)

      if (!page.every(isProduct)) {
        throw new Error('Invalid product response.')
      }

      for (const product of page) {
        if (identifiers.has(product.id)) {
          throw new Error('Unexpected product pagination.')
        }

        identifiers.add(product.id)
        products.push(product)
      }

      if (page.length < limit) {
        return products
      }
    }

    throw new Error('Product pagination limit exceeded.')
  }

  function createProduct(
    token: string,
    body: ProductRequest,
  ) {
    return apiRequest<Product>('catalog', '/products', {
      method: 'POST',
      token,
      body,
    })
  }

  function updateProduct(
    token: string,
    productId: string,
    body: ProductRequest,
  ) {
    return apiRequest<Product>(
      'catalog',
      `/products/${encodeURIComponent(productId)}`,
      {
        method: 'PUT',
        token,
        body,
      },
    )
  }

  async function listInventory(
    token: string,
  ): Promise<InventoryItem[]> {
    const response = await apiRequest<unknown>(
      'inventory',
      '/items',
      { token },
    )

    const items = readList(response)

    if (!items.every(isInventoryItem)) {
      throw new Error('Invalid inventory response.')
    }

    return items
  }

  async function listMovements(
    token: string,
  ): Promise<StockMovement[]> {
    const response = await apiRequest<unknown>(
      'inventory',
      '/movements',
      { token },
    )

    const movements = readList(response)

    if (!movements.every(isMovement)) {
      throw new Error('Invalid movement response.')
    }

    return movements
  }

  function registerMovement(
    token: string,
    body: MovementRequest,
  ) {
    return apiRequest<StockMovement>(
      'inventory',
      '/movements',
      {
        method: 'POST',
        token,
        body,
      },
    )
  }

  async function loadWorkspace(
    token: string,
  ): Promise<WorkspaceData> {
    const [products, inventory, movements] =
      await Promise.all([
        listProducts(token),
        listInventory(token),
        listMovements(token),
      ])

    return {
      products,
      inventory,
      movements,
    }
  }

  return {
    register,
    login,
    getProfile,
    listBatches,
    getBatch,
    registerBatch,
    updateBatch,
    closeBatch,
    expirationSummary,
    getExpirationSettings,
    updateExpirationSettings,
    listProducts,
    createProduct,
    updateProduct,
    listInventory,
    listMovements,
    registerMovement,
    loadWorkspace,
  }
}
