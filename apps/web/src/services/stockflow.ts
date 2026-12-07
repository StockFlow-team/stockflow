import { createStockFlowClient } from '@stockflow/api-client'

export const {
  listProducts,
  createProduct,
  updateProduct,
  listInventory,
  listMovements,
  registerMovement,
  loadWorkspace,
} = createStockFlowClient()
