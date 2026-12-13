import assert from 'node:assert/strict'
import test from 'node:test'
import { APP_ORIGIN, createTransport } from '../src/transport.ts'

function request(path, method = 'GET') {
  return new Request(APP_ORIGIN + path, {
    method,
    headers: {
      Origin: APP_ORIGIN,
      Authorization: 'Bearer test-only',
      Cookie: 'ignored',
      'Content-Type': 'application/json',
    },
    body: method === 'GET' ? undefined : '{"quantity":1}',
  })
}

test('forwards the shared client operations to QA without cookies or redirects', async () => {
  const calls = []
  const send = createTransport('qa', async (url, options) => {
    calls.push([url, options.method, options.body])
    assert.equal(options.headers.get('Authorization'), 'Bearer test-only')
    assert.equal(options.headers.has('Cookie'), false)
    assert.equal(options.redirect, 'error')
    return Response.json([], { status: 201 })
  })

  for (const [method, path] of [
    ['GET', '/api/catalog/products?limit=20&offset=40'],
    ['POST', '/api/catalog/products'],
    ['PUT', '/api/catalog/products/abc-123'],
    ['GET', '/api/inventory/items'],
    ['GET', '/api/inventory/movements'],
    ['POST', '/api/inventory/movements'],
  ]) {
    const result = await send(request(path, method))
    assert.equal(result.status, 201)
    assert.deepEqual(await result.json(), [])
    assert.deepEqual(calls.pop(), [
      `https://dr9gmbwtal.execute-api.us-east-1.amazonaws.com${path}`,
      method,
      method === 'GET' ? undefined : '{"quantity":1}',
    ])
  }
})

test('rejects foreign origins, unsupported operations and missing keys before sending', async () => {
  assert.throws(() => createTransport('https://example.org'))
  const send = createTransport('qa', () => assert.fail('Unexpected network call'))
  const foreign = request('/api/inventory/items')
  foreign.headers.set('Origin', 'https://example.org')

  for (const input of [
    foreign,
    new Request('https://example.org/api/inventory/items'),
    request('/api/inventory/items?target=https://example.org'),
    request('/api/catalog/products', 'DELETE'),
    request('/api/catalog/products/a%2Fb', 'PUT'),
    request('/api/inventory/other'),
  ]) {
    assert.equal((await send(input)).status, 403)
  }
  assert.equal((await send(new Request(`${APP_ORIGIN}/api/inventory/items`))).status, 401)
})

test('preserves an expired session status and sanitizes network failures', async () => {
  const expired = createTransport('qa', async () => new Response('private', { status: 401 }))
  const unavailable = createTransport('qa', async () => { throw new Error('private') })
  for (const [send, status] of [[expired, 401], [unavailable, 503]]) {
    const result = await send(request('/api/inventory/items'))
    assert.equal(result.status, status)
    assert.equal(await result.text(), '')
  }
})
