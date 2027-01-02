import assert from 'node:assert/strict'
import test from 'node:test'
import { createApiRequest, ApiError } from '../../../packages/api-client/src/api.ts'
import { createStockFlowClient } from '../../../packages/api-client/src/stockflow.ts'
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

test('only public Identity POSTs omit authorization on Android', async () => {
  const sent = []
  const send = createNativeFetch({
    async request(options) {
      sent.push(options)
      return { status: 200, contentType: 'application/json', body: '{}' }
    },
  })
  for (const path of ['/api/identity/register', '/api/identity/login']) {
    const result = await send(path, { method: 'POST', body: '{}',
      headers: { Authorization: 'stale', 'Content-Type': 'application/json' } })
    assert.equal(result.status, 200)
    assert.equal(sent.pop().authorization, undefined)
    assert.equal((await send(path)).status, 401)
  }
  for (const path of ['/api/identity/me', '/api/expiration/summary', '/api/expiration/batches?limit=10&offset=0']) {
    assert.equal((await send(path)).status, 401)
    await send(path, { headers: { Authorization: 'Bearer test' } })
    assert.equal(sent.pop().authorization, 'Bearer test')
  }
})

test('Android gets a DELETE without a body, an empty object for actions, and returns 204', async () => {
  const sent = []
  const client = createStockFlowClient('', createNativeFetch({
    async request(options) {
      sent.push([options.method, options.path, options.body])
      return options.method === 'DELETE'
        ? { status: 204, contentType: '', body: '' }
        : { status: 200, contentType: 'application/json', body: '[]' }
    },
  }))
  assert.equal(await client.deleteRule('test', 'product'), undefined)
  assert.equal(await client.deleteTarget('test', 'product'), undefined)
  await client.acknowledgeAlert('test', 'alert')
  await client.decideSuggestion('test', 'suggestion', 'accept')
  await client.listAlerts('test', { status: 'OPEN', limit: 11 })
  await client.listDeliveries('test', 10)
  assert.deepEqual(sent, [
    ['DELETE', '/api/monitoring/rules/product', undefined],
    ['DELETE', '/api/replenishment/targets/product', undefined],
    ['POST', '/api/alerts/alert/acknowledge', '{}'],
    ['POST', '/api/replenishment/suggestions/suggestion/accept', '{}'],
    ['GET', '/api/alerts?limit=11&offset=0&status=OPEN', undefined],
    ['GET', '/api/notifications?limit=10&offset=0', undefined],
  ])
})
