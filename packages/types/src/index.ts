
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
