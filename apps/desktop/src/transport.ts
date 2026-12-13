export const APP_ORIGIN = 'stockflow://app'

const backends = new Map([
  ['qa', 'https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com'],
])

function supported(method: string, { pathname, search }: URL): boolean {
  if (method === 'GET' && pathname === '/api/catalog/products') {
    return /^\?limit=[1-9]\d*&offset=\d+$/.test(search)
  }

  if (search) return false

  switch (method) {
    case 'GET':
      return pathname === '/api/inventory/items' ||
        pathname === '/api/inventory/movements'
    case 'POST':
      return pathname === '/api/catalog/products' ||
        pathname === '/api/inventory/movements'
    case 'PUT':
      return /^\/api\/catalog\/products\/[\w-]+$/.test(pathname)
    default:
      return false
  }
}

function failure(status: number) {
  return new Response(null, { status, headers: { 'Cache-Control': 'no-store' } })
}

// Only the main process selects a destination. Never forward cookies, proxy
// headers, redirects or server-supplied HTML to the local renderer.
export function createTransport(environment = 'qa', send: typeof fetch = fetch) {
  const origin = backends.get(environment)
  if (!origin || !origin.startsWith('https://')) {
    throw new Error('Unsupported StockFlow environment.')
  }

  return async (request: Request): Promise<Response> => {
    const { method, headers } = request
    const url = new URL(request.url)
    const source = headers.get('origin')

    if (
      !request.url.startsWith(`${APP_ORIGIN}/`) ||
      (source !== null && source !== APP_ORIGIN) ||
      !supported(method, url)
    ) {
      return failure(403)
    }

    const authorization = headers.get('authorization')
    if (!authorization || !/^Bearer \S+$/.test(authorization)) {
      return failure(401)
    }

    const outgoing = new Headers({
      Accept: 'application/json',
      Authorization: authorization,
    })

    let body: string | undefined
    if (method !== 'GET') {
      if (headers.get('content-type') !== 'application/json') return failure(415)
      body = await request.text()
      if (!body || body.length > 65536) return failure(400)
      outgoing.set('Content-Type', 'application/json')
    }

    try {
      const response = await send(`${origin}${url.pathname}${url.search}`, {
        method,
        headers: outgoing,
        body,
        cache: 'no-store',
        credentials: 'omit',
        redirect: 'error',
        signal: AbortSignal.timeout(30000),
      })

      const type = response.headers.get('content-type') ?? ''
      if (!response.ok || response.status === 204 || !type.includes('json')) {
        await response.body?.cancel()
        return failure(response.ok && response.status !== 204 ? 502 : response.status)
      }

      return new Response(await response.arrayBuffer(), {
        status: response.status,
        headers: {
          'Content-Type': 'application/json',
          'Cache-Control': 'no-store',
          'X-Content-Type-Options': 'nosniff',
        },
      })
    } catch {
      return failure(503)
    }
  }
}
