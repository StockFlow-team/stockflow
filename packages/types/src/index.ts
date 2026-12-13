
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

export interface WorkspaceData {
  products: Product[]
  inventory: InventoryItem[]
  movements: StockMovement[]
}

export const LOW_STOCK_THRESHOLD = 10

export type Role = 'OWNER' | 'MANAGER' | 'VIEWER'
export type Permission = `${'catalog' | 'inventory' | 'expiration'}.${'read' | 'write'}`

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
