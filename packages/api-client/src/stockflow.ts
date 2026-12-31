import { createApiRequest, type ApiService } from './api.ts'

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
  MonitoringSettings, ProductRule, Thresholds,
  PageFilters, AlertStatus, StockAlert, AlertSummary,
  NotificationSettings, NotificationDelivery,
  ReplenishmentSettings, ProductTarget, SuggestionStatus, ReplenishmentSuggestion,
} from '@stockflow/types'

const pageSize = 100
const maxOffset = 10000
const thresholdsTimeout = 5000

function pageQuery({ status, limit = 20, offset = 0 }: PageFilters<string>) {
  const query = new URLSearchParams({ limit: String(limit), offset: String(offset) })
  if (status) query.set('status', status)
  return `?${query}`
}

// Native transports ignore abort signals, so stop waiting instead of cancelling.
async function within<T>(milliseconds: number, request: Promise<T>): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined
  try {
    return await Promise.race([request, new Promise<never>((_, reject) => {
      timer = setTimeout(() => reject(new Error('The service took too long to respond.')), milliseconds)
    })])
  } finally {
    clearTimeout(timer)
  }
}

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

function isCount(value: unknown): value is number {
  return Number.isSafeInteger(value) && Number(value) >= 0
}

function isRule(value: unknown): value is ProductRule {
  const rule = value as ProductRule | null
  return typeof rule?.productId === 'string' && isCount(rule.lowStockThreshold)
}

function isTarget(value: unknown): value is ProductTarget {
  const target = value as ProductTarget | null
  return typeof target?.productId === 'string' && isCount(target.targetStock)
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

  // Keeps the latest row of a product that moves to another page while loading.
  async function listByProduct<T extends { productId: string }>(
    service: ApiService, path: string, token: string,
    valid: (value: unknown) => value is T,
  ): Promise<T[]> {
    const rows = new Map<string, T>()
    for (let offset = 0; offset <= maxOffset; offset += pageSize) {
      const page = readList(await apiRequest<unknown>(
        service, path + pageQuery({ limit: pageSize, offset }), { token },
      ))
      if (!page.every(valid)) throw new Error(`Invalid ${service} response.`)
      for (const row of page) rows.set(row.productId, row)
      if (page.length < pageSize) break
    }
    return [...rows.values()]
  }

  function listInventory(token: string) {
    return listByProduct('inventory', '/items', token, isInventoryItem)
  }

  async function listMovements(
    token: string,
  ): Promise<StockMovement[]> {
    const response = await apiRequest<unknown>(
      'inventory',
      '/movements' + pageQuery({ limit: pageSize }),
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

  function getMonitoringSettings(token: string) {
    return apiRequest<MonitoringSettings>('monitoring', '/settings', { token })
  }

  function updateMonitoringSettings(token: string, { lowStockThreshold }: MonitoringSettings) {
    return apiRequest<MonitoringSettings>('monitoring', '/settings', {
      token, method: 'PUT', body: { lowStockThreshold },
    })
  }

  function listRules(token: string) {
    return listByProduct('monitoring', '/rules', token, isRule)
  }

  function saveRule(token: string, productId: string, { lowStockThreshold }: MonitoringSettings) {
    return apiRequest<ProductRule>('monitoring', `/rules/${encodeURIComponent(productId)}`, {
      token, method: 'PUT', body: { lowStockThreshold },
    })
  }

  function deleteRule(token: string, productId: string) {
    return apiRequest<void>('monitoring', `/rules/${encodeURIComponent(productId)}`, {
      token, method: 'DELETE',
    })
  }

  async function loadThresholds(token: string): Promise<Thresholds> {
    const [settings, rules] = await Promise.all([getMonitoringSettings(token), listRules(token)])
    if (!isCount(settings?.lowStockThreshold)) throw new Error('Invalid monitoring response.')
    return { lowStockThreshold: settings.lowStockThreshold, rules }
  }

  function listAlerts(token: string, filters: PageFilters<AlertStatus> = {}) {
    return apiRequest<StockAlert[]>('alerts', pageQuery(filters), { token })
  }

  function alertSummary(token: string) {
    return apiRequest<AlertSummary>('alerts', '/summary', { token })
  }

  function acknowledgeAlert(token: string, id: string) {
    return apiRequest<StockAlert>('alerts', `/${encodeURIComponent(id)}/acknowledge`, {
      token, method: 'POST', body: {},
    })
  }

  function getNotificationSettings(token: string) {
    return apiRequest<NotificationSettings>('notifications', '/settings', { token })
  }

  function updateNotificationSettings(token: string, { recipientEmail, enabled }: NotificationSettings) {
    return apiRequest<NotificationSettings>('notifications', '/settings', {
      token, method: 'PUT', body: { recipientEmail, enabled },
    })
  }

  function listDeliveries(token: string, limit: number) {
    return apiRequest<NotificationDelivery[]>('notifications', pageQuery({ limit }), { token })
  }

  function getReplenishmentSettings(token: string) {
    return apiRequest<ReplenishmentSettings>('replenishment', '/settings', { token })
  }

  function updateReplenishmentSettings(token: string, { targetStock }: ReplenishmentSettings) {
    return apiRequest<ReplenishmentSettings>('replenishment', '/settings', {
      token, method: 'PUT', body: { targetStock },
    })
  }

  function listTargets(token: string) {
    return listByProduct('replenishment', '/targets', token, isTarget)
  }

  function saveTarget(token: string, productId: string, { targetStock }: ReplenishmentSettings) {
    return apiRequest<ProductTarget>('replenishment', `/targets/${encodeURIComponent(productId)}`, {
      token, method: 'PUT', body: { targetStock },
    })
  }

  function deleteTarget(token: string, productId: string) {
    return apiRequest<void>('replenishment', `/targets/${encodeURIComponent(productId)}`, {
      token, method: 'DELETE',
    })
  }

  function listSuggestions(token: string, filters: PageFilters<SuggestionStatus> = {}) {
    return apiRequest<ReplenishmentSuggestion[]>('replenishment', '/suggestions' + pageQuery(filters), { token })
  }

  function decideSuggestion(token: string, id: string, decision: 'accept' | 'dismiss') {
    return apiRequest<ReplenishmentSuggestion>('replenishment',
      `/suggestions/${encodeURIComponent(id)}/${decision}`, { token, method: 'POST', body: {} })
  }

  // Each part loads on its own, so a failing service does not hide the data of the others.
  async function loadWorkspace(
    token: string, readThresholds: boolean,
  ): Promise<{ data: Partial<WorkspaceData>, error?: unknown }> {
    const [products, inventory, movements, thresholds] =
      await Promise.allSettled([
        listProducts(token),
        listInventory(token),
        listMovements(token),
        readThresholds ? within(thresholdsTimeout, loadThresholds(token)) : null,
      ])

    const data: Partial<WorkspaceData> = {
      thresholds: thresholds.status === 'fulfilled' ? thresholds.value : null,
    }
    if (products.status === 'fulfilled') data.products = products.value
    if (inventory.status === 'fulfilled') data.inventory = inventory.value
    if (movements.status === 'fulfilled') data.movements = movements.value

    const failed = [products, inventory, movements].find(part => part.status === 'rejected')
    return { data, error: failed?.reason }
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
    updateMonitoringSettings,
    saveRule,
    deleteRule,
    loadThresholds,
    listAlerts,
    alertSummary,
    acknowledgeAlert,
    getNotificationSettings,
    updateNotificationSettings,
    listDeliveries,
    getReplenishmentSettings,
    updateReplenishmentSettings,
    listTargets,
    saveTarget,
    deleteTarget,
    listSuggestions,
    decideSuggestion,
    loadWorkspace,
  }
}
