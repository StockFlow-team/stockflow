import { createStockFlowClient } from '@stockflow/api-client'

declare global {
  interface Window {
    stockFlowFetch?: typeof fetch
  }
}

export const identity = createStockFlowClient('', window.stockFlowFetch)
