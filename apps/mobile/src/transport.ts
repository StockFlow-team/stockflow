interface StockFlowApi {
  request(options: {
    method: string
    path: string
    authorization?: string
    body?: string
  }): Promise<{ status: number; contentType: string; body: string }>
}

declare global {
  interface Window {
    Capacitor?: { Plugins: { StockFlowApi?: StockFlowApi } }
    stockFlowFetch?: typeof fetch
  }
}

// The shared client sends relative paths. Android selects the approved build origin.
export function createNativeFetch(api?: StockFlowApi): typeof fetch {
  return async (path, options = {}) => {
    if (typeof path !== 'string' || !path.startsWith('/api/')) {
      throw new Error('Unsupported API path.')
    }

    const headers = new Headers(options.headers)
    const anonymous = options.method === 'POST' &&
      (path === '/api/identity/register' || path === '/api/identity/login')
    const authorization = anonymous ? undefined : headers.get('Authorization') ?? undefined
    if (!anonymous && !authorization) return new Response(null, { status: 401 })
    if (!api) throw new Error('The StockFlow Android connection is unavailable.')

    const { body, method = 'GET' } = options
    if (body != null && (typeof body !== 'string' || headers.get('Content-Type') !== 'application/json')) {
      throw new Error('Unsupported request body.')
    }

    try {
      const response = await api.request({ method, path, authorization, body: body ?? undefined })
      return new Response(response.status === 204 ? null : response.body, {
        status: response.status,
        headers: { 'Content-Type': response.contentType, 'Cache-Control': 'no-store' },
      })
    } catch {
      return new Response(null, { status: 503 })
    }
  }
}

if (typeof window !== 'undefined') {
  window.stockFlowFetch = createNativeFetch(window.Capacitor?.Plugins.StockFlowApi)
}
