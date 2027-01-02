export type ApiService = 'catalog' | 'inventory' | 'identity' | 'expiration'
  | 'monitoring' | 'alerts' | 'notifications' | 'replenishment'

const API_PATHS: Record<ApiService, string> = {
  identity: '/api/identity',
  expiration: '/api/expiration',
  catalog: '/api/catalog',
  inventory: '/api/inventory',
  monitoring: '/api/monitoring',
  alerts: '/api/alerts',
  notifications: '/api/notifications',
  replenishment: '/api/replenishment',
}

const HTTP_ERROR_MESSAGES: Record<number, string> = {
  400: 'The submitted information is invalid.',
  401: 'Your session is invalid or has expired.',
  403: 'You do not have permission for this operation.',
  404: 'The requested resource was not found.',
  409: 'The operation conflicts with existing data.',
  422: 'The operation could not be processed.',
  429: 'Too many requests. Please try again.',
  503: 'Service unavailable. Check your connection and try again.',
  504: 'The service took too long to respond. Refresh before retrying.',
}

export class ApiError extends Error {
  readonly status: number

  constructor(message: string, status: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

export type ApiRequestOptions = Omit<RequestInit, 'body'> & {
  token?: string
  body?: unknown
}

function normalizeBaseUrl(baseUrl: string): string {
  const value = baseUrl.trim()

  if (!value) {
    return ''
  }

  const url = new URL(value)

  if (
    url.protocol !== 'https:' ||
    url.username ||
    url.password ||
    url.search ||
    url.hash ||
    url.pathname !== '/'
  ) {
    throw new Error('The API base URL must be an HTTPS origin.')
  }

  return url.origin
}

export function createApiRequest(
  baseUrl = '',
  fetcher: typeof fetch = (...args) => fetch(...args),
) {
  const origin = normalizeBaseUrl(baseUrl)

  return async function apiRequest<T>(
    service: ApiService,
    path: string,
    options: ApiRequestOptions,
  ): Promise<T> {
    const { token, body, ...requestOptions } = options

    const anonymous = service === 'identity' && options.method === 'POST' &&
      (path === '/login' || path === '/register')

    if (!anonymous && !token?.trim()) {
      throw new ApiError('Authentication is required.', 401)
    }

    // Collections at the root of a service have no trailing slash, only a query.
    if (!/^(?:\?|\/(?!\/))/.test(path)) {
      throw new Error('Invalid API path.')
    }

    const headers = new Headers(requestOptions.headers)

    headers.set('Accept', 'application/json')
    if (anonymous) headers.delete('Authorization')
    else headers.set('Authorization', `Bearer ${token}`)

    if (body !== undefined) {
      headers.set('Content-Type', 'application/json')
    }

    const response = await fetcher(
      `${origin}${API_PATHS[service]}${path}`,
      {
        ...requestOptions,
        headers,
        cache: 'no-store',
        credentials: 'omit',
        redirect: 'error',
        body: body === undefined
          ? undefined
          : JSON.stringify(body),
      },
    )

    if (!response.ok) {
      throw new ApiError(
        HTTP_ERROR_MESSAGES[response.status]
          ?? 'The service could not complete the request.',
        response.status,
      )
    }

    if (response.status === 204) {
      return undefined as T
    }

    const contentType = response.headers.get('content-type')

    if (!contentType?.includes('json')) {
      throw new ApiError('Unexpected server response.', 502)
    }

    return await response.json() as T
  }
}
