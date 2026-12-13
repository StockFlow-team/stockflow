import { createApiRequest } from './api'

import type {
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
    listProducts,
    createProduct,
    updateProduct,
    listInventory,
    listMovements,
    registerMovement,
    loadWorkspace,
  }
}
