import assert from 'node:assert/strict'
import test from 'node:test'
import { createApiRequest, ApiError } from '../../../packages/api-client/src/api.ts'
import { createNativeFetch } from '../src/transport.ts'

test('the shared client sends only the API path, method, bearer header and JSON to Android', async () => {
  const calls = []
  const api = createApiRequest('', createNativeFetch({
    async request(options) {
      calls.push(options)
      return { status: 201, contentType: 'application/json', body: '{"quantityAfter":5}' }
    },
  }))

  await api('catalog', '/products?limit=20&offset=40', { token: 'test' })
  assert.equal(calls[0].path, '/api/catalog/products?limit=20&offset=40')
  assert.equal(calls[0].method, 'GET')
  const body = { type: 'OUT', quantity: 15 }
  const result = await api('inventory', '/movements', { token: 'test', method: 'POST', body })
  assert.deepEqual(calls[1], {
    method: 'POST',
    path: '/api/inventory/movements',
    authorization: 'Bearer test',
    body: JSON.stringify(body),
  })
  assert.equal(result.quantityAfter, 5)
})

test('Android refuses absolute URLs and preserves expired sessions and connectivity errors', async () => {
  const send = createNativeFetch({
    async request() {
      return { status: 401, contentType: 'application/json', body: '{}' }
    },
  })
  await assert.rejects(send('https://example.org/api/inventory/items'), /Unsupported API path/)
  const offline = createNativeFetch({ request: async () => { throw new Error('offline') } })
  for (const [fetcher, status] of [[send, 401], [offline, 503]]) {
    const api = createApiRequest('', fetcher)
    await assert.rejects(api('inventory', '/items', { token: 'test' }),
      error => error instanceof ApiError && error.status === status)
  }
})
