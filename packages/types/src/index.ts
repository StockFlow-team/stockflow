
export interface Product {
  id: string
  sku: string
  name: string
  description?: string | null
  category?: string | null
  active?: boolean
}

export interface ProductRequest {
  sku: string
  name: string
  description: string
  category: string
}

export interface InventoryItem {
  productId: string
  quantity: number
}

export type MovementType = 'IN' | 'OUT'

export interface MovementRequest {
  movementId: string
  productId: string
  type: MovementType
  quantity: number
}

export interface StockMovement extends MovementRequest {
  quantityAfter?: number
}

export interface MonitoringSettings {
  lowStockThreshold: number
}

export interface ProductRule extends MonitoringSettings {
  productId: string
  updatedAt: string
}

export interface Thresholds extends MonitoringSettings {
  rules: ProductRule[]
}

export interface WorkspaceData {
  products: Product[]
  inventory: InventoryItem[]
  movements: StockMovement[]
  // Null when Monitoring did not answer or the session cannot read it.
  thresholds: Thresholds | null
}

export type Role = 'OWNER' | 'MANAGER' | 'VIEWER'
export type Permission = `${
  'catalog' | 'inventory' | 'expiration' | 'monitoring' | 'alerts' | 'notifications' | 'replenishment'
}.${'read' | 'write'}`

export interface LoginRequest {
  email: string
  password: string
}

export interface RegistrationRequest extends LoginRequest {
  displayName: string
}

export interface UserProfile {
  userId: string
  tenantId: string
  displayName: string
  email: string
  role: Role
}

export interface LoginResponse {
  accessToken: string
  tokenType: 'Bearer'
  expiresIn: number
}

export type ExpirationStatus = 'VALID' | 'EXPIRING_SOON' | 'EXPIRES_TODAY' | 'EXPIRED' | 'CLOSED'

export interface BatchUpdate {
  batchCode: string
  manufacturedOn?: string | null
  expiresOn: string
}

export interface BatchRegistration extends BatchUpdate {
  productId: string
}

export interface ProductBatch extends BatchRegistration {
  id: string
  tenantId: string
  status: ExpirationStatus
  closedAt: string | null
  createdAt: string
  updatedAt: string
}

export interface BatchFilters {
  productId?: string
  status?: ExpirationStatus
  limit?: number
  offset?: number
}

export interface ExpirationSettings {
  warningDays: number
}

export interface ExpirationSummary extends ExpirationSettings {
  asOf: string
  valid: number
  expiringSoon: number
  expiresToday: number
  expired: number
  closed: number
}

export interface PageFilters<Status extends string> {
  status?: Status
  limit?: number
  offset?: number
}

export type AlertStatus = 'OPEN' | 'ACKNOWLEDGED' | 'RESOLVED'

export interface StockAlert {
  id: string
  productId: string
  condition: 'LOW_STOCK'
  status: AlertStatus
  quantity: number
  threshold: number
  openedAt: string
  acknowledgedAt: string | null
  acknowledgedBy: string | null
  resolvedAt: string | null
  updatedAt: string
}

export interface AlertSummary {
  open: number
  acknowledged: number
  resolved: number
}

export interface NotificationSettings {
  recipientEmail: string | null
  enabled: boolean
}

export type DeliveryStatus = 'PENDING' | 'SENT' | 'FAILED' | 'SKIPPED'

export interface NotificationDelivery {
  id: string
  alertId: string
  productId: string
  productName: string | null
  productSku: string | null
  quantity: number
  threshold: number
  recipientEmail: string | null
  status: DeliveryStatus
  attempts: number
  lastError: string | null
  createdAt: string
  updatedAt: string
  sentAt: string | null
}

export interface ReplenishmentSettings {
  targetStock: number
}

export interface ProductTarget extends ReplenishmentSettings {
  productId: string
  updatedAt: string
}

export type SuggestionStatus = 'PENDING' | 'ACCEPTED' | 'DISMISSED' | 'CLOSED'

export interface ReplenishmentSuggestion {
  id: string
  productId: string
  productName: string | null
  productSku: string | null
  status: SuggestionStatus
  quantity: number
  threshold: number
  targetStock: number
  suggestedUnits: number
  createdAt: string
  updatedAt: string
  decidedAt: string | null
  decidedBy: string | null
  closedAt: string | null
}
