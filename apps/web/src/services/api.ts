
export type ApiService = 'catalog' | 'inventory'

const API_PATHS: Record<ApiService, string> = {
  catalog: '/api/catalog',
  inventory: '/api/inventory',
}

export class ApiError extends Error {
  readonly status: number

  constructor(message: string, status: number) {
    super(message)
    this.name = 'ApiError'
    this.status = status
  }
}

type ApiRequestOptions = Omit<RequestInit, 'body'> & {
  token: string
  body?: unknown
}

export async function apiRequest<T>(
  service: ApiService,
  path: string,
  options: ApiRequestOptions,
): Promise<T> {
  const { token, body, ...requestOptions } = options

  if (!token.trim()) {
    throw new ApiError('Authentication is required.', 401)
  }

  if (!path.startsWith('/') || path.startsWith('//')) {
    throw new Error('Invalid API path.')
  }

  const headers = new Headers(requestOptions.headers)

  headers.set('Accept', 'application/json')
  headers.set('Authorization', `Bearer ${token}`)

  if (body !== undefined) {
    headers.set('Content-Type', 'application/json')
  }

  const response = await fetch(
    `${API_PATHS[service]}${path}`,
    {
      ...requestOptions,
      headers,
      cache: 'no-store',
      body: body === undefined
        ? undefined
        : JSON.stringify(body),
    },
  )

  if (!response.ok) {
    const messages: Record<number, string> = {
      400: 'The submitted information is invalid.',
      401: 'Your session is invalid or has expired.',
      403: 'You do not have permission for this operation.',
      404: 'The requested resource was not found.',
      409: 'The operation conflicts with existing data.',
      422: 'The operation could not be processed.',
      429: 'Too many requests. Please try again.',
    }

    throw new ApiError(
      messages[response.status]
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
