import assert from 'node:assert/strict'
import test from 'node:test'
import { APP_ORIGIN, createTransport } from '../src/transport.ts'

const items = '/api/inventory/items?limit=100&offset=0'
const bodyless = ['GET', 'DELETE']

function request(path, method = 'GET') {
  return new Request(APP_ORIGIN + path, {
    method,
    headers: {
      Origin: APP_ORIGIN,
      Authorization: 'Bearer test-only',
      Cookie: 'ignored',
      'Content-Type': 'application/json',
    },
    body: bodyless.includes(method) ? undefined : '{"quantity":1}',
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
    ['GET', '/api/inventory/items?limit=100&offset=10000'],
    ['GET', '/api/inventory/movements?limit=100&offset=0'],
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
  const foreign = request(items)
  foreign.headers.set('Origin', 'https://example.org')

  for (const input of [
    foreign,
    new Request('https://example.org' + items),
    request('/api/inventory/items'),
    request(items + '&target=https://example.org'),
    request('/api/catalog/products', 'DELETE'),
    request('/api/catalog/products/a%2Fb', 'PUT'),
    request('/api/inventory/other'),
  ]) {
    assert.equal((await send(input)).status, 403)
  }
  assert.equal((await send(new Request(APP_ORIGIN + items))).status, 401)
})

test('preserves an expired session status and sanitizes network failures', async () => {
  const expired = createTransport('qa', async () => new Response('private', { status: 401 }))
  const unavailable = createTransport('qa', async () => { throw new Error('private') })
  for (const [send, status] of [[expired, 401], [unavailable, 503]]) {
    const result = await send(request(items))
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

const id = '11111111-2222-3333-4444-555555555555'
const page = '?limit=11&offset=10'

test('forwards every Monitoring, Alerts, Notifications and Replenishment operation of the client', async () => {
  const calls = []
  const send = createTransport('qa', async (url, options) => {
    calls.push([options.method, new URL(url).pathname + new URL(url).search, options.body])
    return options.method === 'DELETE' ? new Response(null, { status: 204 }) : Response.json({})
  })
  for (const [method, path] of [
    ['GET', '/api/monitoring/settings'], ['PUT', '/api/monitoring/settings'],
    ['GET', '/api/monitoring/rules?limit=100&offset=10000'],
    ['PUT', `/api/monitoring/rules/${id}`], ['DELETE', `/api/monitoring/rules/${id}`],
    ['GET', '/api/alerts/summary'], ['GET', '/api/alerts' + page],
    ...['OPEN', 'ACKNOWLEDGED', 'RESOLVED'].map(status => ['GET', `/api/alerts${page}&status=${status}`]),
    ['POST', `/api/alerts/${id}/acknowledge`],
    ['GET', '/api/notifications/settings'], ['PUT', '/api/notifications/settings'],
    ['GET', '/api/notifications?limit=10&offset=0'],
    ['GET', '/api/replenishment/settings'], ['PUT', '/api/replenishment/settings'],
    ['GET', '/api/replenishment/targets?limit=100&offset=0'],
    ['PUT', `/api/replenishment/targets/${id}`], ['DELETE', `/api/replenishment/targets/${id}`],
    ['GET', '/api/replenishment/suggestions' + page],
    ...['PENDING', 'ACCEPTED', 'DISMISSED', 'CLOSED']
      .map(status => ['GET', `/api/replenishment/suggestions${page}&status=${status}`]),
    ['POST', `/api/replenishment/suggestions/${id}/accept`],
    ['POST', `/api/replenishment/suggestions/${id}/dismiss`],
  ]) {
    const result = await send(request(path, method))
    assert.equal(result.status, method === 'DELETE' ? 204 : 200, `${method} ${path}`)
    assert.deepEqual(calls.pop(), [method, path, bodyless.includes(method) ? undefined : '{"quantity":1}'])
  }
  assert.equal(calls.length, 0)
})

test('rejects other methods, paths, IDs and queries of the new services before sending', async () => {
  const send = createTransport('qa', () => assert.fail('Unexpected network call'))
  for (const [method, path] of [
    ['DELETE', '/api/monitoring/settings'], ['POST', '/api/monitoring/settings'],
    ['GET', '/api/monitoring/settings?tenant=x'], ['GET', '/api/monitoring/products' + page],
    ['GET', '/api/monitoring/rules'], ['GET', `/api/monitoring/rules/${id}`], ['POST', `/api/monitoring/rules/${id}`],
    ['PUT', '/api/monitoring/rules/other'], ['DELETE', '/api/monitoring/rules'],
    ['DELETE', '/api/monitoring/rules/1'], ['DELETE', `/api/monitoring/rules/${id}?force=true`],
    ['DELETE', `/api/monitoring/rules/${id}/`], ['DELETE', `/api/monitoring/rules/${id}0`],
    ['GET', '/api/alerts'], ['GET', '/api/alerts/' + page], ['GET', `/api/alerts/${id}`],
    ['GET', '/api/alerts?limit=0&offset=0'], ['GET', '/api/alerts?limit=101&offset=0'],
    ['GET', '/api/alerts?limit=10&offset=10001'], ['GET', '/api/alerts?limit=10&offset=-1'],
    ['GET', '/api/alerts?offset=0&limit=10'], ['GET', `/api/alerts${page}&status=PENDING`],
    ['GET', `/api/alerts${page}&status=OPEN&status=OPEN`], ['GET', `/api/alerts${page}&productId=${id}`],
    ['POST', '/api/alerts/x/acknowledge'], ['PUT', `/api/alerts/${id}/acknowledge`],
    ['POST', `/api/alerts/${id}/resolve`], ['DELETE', `/api/alerts/${id}`],
    ['GET', '/api/notifications'], ['GET', `/api/notifications${page}&status=SENT`],
    ['GET', `/api/notifications/${id}`], ['POST', '/api/notifications'], ['DELETE', '/api/notifications/settings'],
    ['GET', '/api/replenishment/targets'], ['DELETE', '/api/replenishment/targets/x'],
    ['GET', `/api/replenishment/suggestions/${id}`], ['GET', `/api/replenishment/suggestions${page}&status=OPEN`],
    ['DELETE', `/api/replenishment/suggestions/${id}`], ['POST', `/api/replenishment/suggestions/${id}/close`],
    ['PUT', `/api/replenishment/suggestions/${id}/accept`], ['POST', '/api/replenishment/suggestions/x/accept'],
    ['DELETE', `/api/expiration/batches/${id}`], ['DELETE', `/api/catalog/products/${id}`],
  ]) {
    assert.equal((await send(request(path, method))).status, 403, `${method} ${path}`)
  }
})

test('only a DELETE omits the JSON body', async () => {
  const send = createTransport('qa', () => assert.fail('Unexpected network call'))
  const headers = { Authorization: 'Bearer test-only' }
  const target = `${APP_ORIGIN}/api/replenishment/targets/${id}`
  const action = `${APP_ORIGIN}/api/alerts/${id}/acknowledge`
  const json = { ...headers, 'Content-Type': 'application/json' }
  for (const [url, options, status] of [
    [target, { method: 'DELETE', headers: json, body: '{}' }, 400],
    [target, { method: 'PUT', headers }, 415],
    [action, { method: 'POST', headers }, 415],
    [action, { method: 'POST', headers: json }, 400],
  ]) {
    assert.equal((await send(new Request(url, options))).status, status)
  }
  assert.equal((await send(new Request(target, { method: 'DELETE' }))).status, 401)
})
