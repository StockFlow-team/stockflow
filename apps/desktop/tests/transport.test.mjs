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

test('local access needs the development module and a fixed loopback endpoint', async () => {
  assert.throws(() => createTransport('local'))
  for (const origin of ['http://localhost:5173', 'http://127.0.0.1:8083', 'https://example.org']) {
    assert.throws(() => createTransport('local', fetch, origin))
  }
  const { origin } = await import('../src/development/loopback.ts')
  const sent = []
  const send = createTransport('local', async (url, options) => {
    sent.push([url, options.headers.has('Authorization')])
    return Response.json({})
  }, origin)
  for (const path of ['/api/identity/login', '/api/identity/register']) {
    const input = request(path, 'POST')
    if (path.endsWith('login')) input.headers.delete('Authorization')
    assert.equal((await send(input)).status, 200)
    assert.deepEqual(sent.pop(), [origin + path, false])
  }
  const root = '/api/expiration/batches'
  const id = '11111111-2222-3333-4444-555555555555'
  const item = root + '/' + id
  for (const [method, path] of [
    ['GET', '/api/identity/me'],
    ['GET', '/api/expiration/summary'],
    ['GET', '/api/expiration/settings'],
    ['PUT', '/api/expiration/settings'],
    ['GET', root + '?limit=11&offset=0&productId=' + id + '&status=EXPIRING_SOON'],
    ['GET', item], ['POST', root], ['PUT', item], ['POST', item + '/close'],
  ]) {
    assert.equal((await send(request(path, method))).status, 200)
    assert.deepEqual(sent.pop(), [origin + path, true])
  }
  for (const path of ['/api/identity/login', '/api/identity/me?tenant=x', root + '?limit=999&offset=0',
    root + '?limit=1&offset=0&redirect=x', root + '/unknown', item + '/close']) {
    assert.equal((await send(request(path))).status, 403)
  }
  assert.equal(sent.length, 0)
})
