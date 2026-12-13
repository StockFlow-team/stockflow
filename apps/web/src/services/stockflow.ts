import { createStockFlowClient } from '@stockflow/api-client'

declare global {
  interface Window {
    stockFlowFetch?: typeof fetch
  }
}

export const {
  listProducts,
  createProduct,
  updateProduct,
  listInventory,
  listMovements,
  registerMovement,
  loadWorkspace,
} = createStockFlowClient('', window.stockFlowFetch)
