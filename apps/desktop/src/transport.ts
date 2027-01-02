export const APP_ORIGIN = 'stockflow://app'

// The only place with the address of QA: the web_url output of Terraform.
export const QA_ORIGIN = 'https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com'

const backends = new Map([['qa', QA_ORIGIN]])

const uuid = '[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}'
const batch = new RegExp(`^/api/expiration/batches/${uuid}$`)
const close = new RegExp(`^/api/expiration/batches/${uuid}/close$`)
const page = '\\?limit=(?:[1-9]\\d?|100)&offset=(?:0|[1-9]\\d{0,3}|10000)'
const filters = new RegExp(
  `^${page}(?:&productId=${uuid})?` +
  '(?:&status=(?:VALID|EXPIRING_SOON|EXPIRES_TODAY|EXPIRED|CLOSED))?$',
)
const acknowledge = new RegExp(`^/api/alerts/${uuid}/acknowledge$`)
const decide = new RegExp(`^/api/replenishment/suggestions/${uuid}/(?:accept|dismiss)$`)
const productLimit = new RegExp(`^/api/(?:monitoring/rules|replenishment/targets)/${uuid}$`)
const settings = /^\/api\/(?:expiration|monitoring|notifications|replenishment)\/settings$/

// The query strings of the lists that the client loads by page.
const lists = new Map([
  ['/api/expiration/batches', filters],
  ['/api/alerts', new RegExp(`^${page}(?:&status=(?:OPEN|ACKNOWLEDGED|RESOLVED))?$`)],
  ['/api/replenishment/suggestions',
    new RegExp(`^${page}(?:&status=(?:PENDING|ACCEPTED|DISMISSED|CLOSED))?$`)],
  ...['/api/inventory/items', '/api/inventory/movements', '/api/monitoring/rules',
    '/api/notifications', '/api/replenishment/targets'].map(path => [path, new RegExp(`^${page}$`)] as const),
])

function supported(method: string, { pathname, search }: URL): boolean {
  if (method === 'GET' && pathname === '/api/catalog/products') {
    return /^\?limit=[1-9]\d*&offset=\d+$/.test(search)
  }

  const list = lists.get(pathname)
  if (method === 'GET' && list) return list.test(search)
  if (search) return false

  switch (method) {
    case 'GET':
      return pathname === '/api/identity/me' || pathname === '/api/expiration/summary' ||
        settings.test(pathname) || batch.test(pathname) || pathname === '/api/alerts/summary'
    case 'POST':
      return pathname === '/api/identity/register' || pathname === '/api/identity/login' ||
        pathname === '/api/expiration/batches' || close.test(pathname) ||
        acknowledge.test(pathname) || decide.test(pathname) ||
        pathname === '/api/catalog/products' ||
        pathname === '/api/inventory/movements'
    case 'PUT':
      return settings.test(pathname) || batch.test(pathname) || productLimit.test(pathname) ||
        /^\/api\/catalog\/products\/[\w-]+$/.test(pathname)
    case 'DELETE':
      return productLimit.test(pathname)
    default:
      return false
  }
}

function failure(status: number) {
  return new Response(null, { status, headers: { 'Cache-Control': 'no-store' } })
}

// Only the main process selects a destination. Never forward cookies, proxy
// headers, redirects or server-supplied HTML to the local renderer.
export function createTransport(
  environment = 'qa', send: typeof fetch = fetch,
  localOrigin?: typeof import('./development/loopback.js').origin,
) {
  const origin = environment === 'local' ? localOrigin : backends.get(environment)
  if (!origin || (environment === 'local'
    ? !/^http:\/\/127\.0\.0\.1:5173$/.test(origin)
    : !origin.startsWith('https://'))) {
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

    const anonymous = method === 'POST' &&
      (url.pathname === '/api/identity/register' || url.pathname === '/api/identity/login')
    const authorization = anonymous ? null : headers.get('authorization')
    if (!anonymous && (!authorization || !/^Bearer \S+$/.test(authorization))) {
      return failure(401)
    }

    const outgoing = new Headers({ Accept: 'application/json' })
    if (authorization) outgoing.set('Authorization', authorization)

    let body: string | undefined
    if (method === 'DELETE') {
      if (request.body) return failure(400)
    } else if (method !== 'GET') {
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
