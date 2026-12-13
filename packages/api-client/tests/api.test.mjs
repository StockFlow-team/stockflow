import test from 'node:test'
import assert from 'node:assert/strict'

import {
  ApiError,
  createApiRequest,
} from '../src/api.ts'

import { createStockFlowClient } from '../src/stockflow.ts'
import { createSession, tokenExpiresAt } from '../src/session.ts'

const TEST_TOKEN = 'test-token'

test('supports relative API URLs', async () => {
  const request = createApiRequest(
    '',
    async (url, options) => {
      assert.equal(url, '/api/catalog/products')
      assert.equal(options.cache, 'no-store')

      assert.equal(
        options.headers.get('Authorization'),
        `Bearer ${TEST_TOKEN}`,
      )

      return Response.json([{ id: 'product-1' }])
    },
  )

  const result = await request(
    'catalog',
    '/products',
    { token: TEST_TOKEN },
  )

  assert.deepEqual(result, [{ id: 'product-1' }])
})

test('supports configurable HTTPS origins', async () => {
  const request = createApiRequest(
    'https://qa.example.org/',
    async (url, options) => {
      assert.equal(
        url,
        'https://qa.example.org/api/inventory/movements',
      )

      assert.equal(options.method, 'POST')

      assert.equal(
        options.headers.get('Content-Type'),
        'application/json',
      )

      assert.deepEqual(
        JSON.parse(options.body),
        {
          productId: 'product-1',
          quantity: 5,
        },
      )

      return Response.json({ quantityAfter: 5 })
    },
  )

  const result = await request(
    'inventory',
    '/movements',
    {
      method: 'POST',
      token: TEST_TOKEN,
      body: {
        productId: 'product-1',
        quantity: 5,
      },
    },
  )

  assert.deepEqual(result, { quantityAfter: 5 })
})

test('rejects missing authentication tokens', async () => {
  const request = createApiRequest(
    '',
    async () => {
      assert.fail('Network requests must not be executed.')
    },
  )

  await assert.rejects(
    () => request('catalog', '/products', { token: '' }),
    {
      name: 'ApiError',
      status: 401,
    },
  )
})

test('rejects insecure or invalid API origins', () => {
  for (const origin of [
    'http://qa.example.org',
    'https://qa.example.org/api',
    'https://user:password@qa.example.org',
    'https://qa.example.org?invalid=true',
    'https://qa.example.org#invalid',
  ]) {
    assert.throws(
      () => createApiRequest(origin),
      /HTTPS origin/,
    )
  }
})

test('rejects invalid API paths', async () => {
  const request = createApiRequest(
    '',
    async () => {
      assert.fail('Network requests must not be executed.')
    },
  )

  await assert.rejects(
    () => request(
      'catalog',
      '//example.org',
      { token: TEST_TOKEN },
    ),
    /Invalid API path/,
  )
})

test('maps HTTP authorization errors', async () => {
  const request = createApiRequest(
    '',
    async () => new Response(null, { status: 403 }),
  )

  await assert.rejects(
    () => request(
      'catalog',
      '/products',
      { token: TEST_TOKEN },
    ),
    (error) => {
      assert.ok(error instanceof ApiError)
      assert.equal(error.status, 403)

      assert.equal(
        error.message,
        'You do not have permission for this operation.',
      )

      return true
    },
  )
})

test('handles empty successful responses', async () => {
  const request = createApiRequest(
    '',
    async () => new Response(null, { status: 204 }),
  )

  const result = await request(
    'catalog',
    '/products',
    { token: TEST_TOKEN },
  )

  assert.equal(result, undefined)
})

test('rejects unexpected response formats', async () => {
  const request = createApiRequest(
    '',
    async () => new Response('<html>Error</html>', {
      status: 200,
      headers: {
        'Content-Type': 'text/html',
      },
    }),
  )

  await assert.rejects(
    () => request(
      'catalog',
      '/products',
      { token: TEST_TOKEN },
    ),
    {
      name: 'ApiError',
      status: 502,
    },
  )
})

test('only registration and login are anonymous and never forward stale authorization', async () => {
  const calls = []
  const send = async (path, options) => {
    calls.push([path, options.method, options.headers.has('Authorization'), Object.keys(JSON.parse(options.body))])
    assert.equal(options.credentials, 'omit')
    assert.equal(options.redirect, 'error')
    return Response.json({})
  }
  const api = createStockFlowClient('', send)
  const credentials = { email: 'sample@example.com', password: '', displayName: 'Demo', tenantId: 'ignored', role: 'ignored' }
  await api.register(credentials)
  await api.login(credentials)
  await createApiRequest('', send)('identity', '/login', {
    method: 'POST', token: TEST_TOKEN, headers: { Authorization: 'stale' }, body: {},
  })
  assert.deepEqual(calls, [
    ['/api/identity/register', 'POST', false, ['displayName', 'email', 'password']],
    ['/api/identity/login', 'POST', false, ['email', 'password']],
    ['/api/identity/login', 'POST', false, []],
  ])
  await assert.rejects(api.getProfile(''), { status: 401 })
  await assert.rejects(createApiRequest('', send)('identity', '/login', {}), { status: 401 })
  await assert.rejects(api.listBatches(''), { status: 401 })
})

test('sends protected Identity and Expiration operations with bounded filters and immutable associations', async () => {
  const requests = []
  const client = createStockFlowClient('', async (path, options) => {
    assert.equal(options.headers.get('Authorization'), 'Bearer ' + TEST_TOKEN)
    requests.push([options.method ?? 'GET', path, options.body ? JSON.parse(options.body) : null])
    return Response.json({})
  })
  const details = { batchCode: 'X', manufacturedOn: null, expiresOn: '2030-01-01' }
  const batch = { ...details, productId: 'product' }
  await client.getProfile(TEST_TOKEN)
  await client.registerBatch(TEST_TOKEN, { ...batch, tenantId: 'ignored' })
  await client.listBatches(TEST_TOKEN, { productId: 'product', status: 'EXPIRED', limit: 11, offset: 10 })
  await client.getBatch(TEST_TOKEN, 'batch')
  await client.updateBatch(TEST_TOKEN, 'batch', batch)
  await client.closeBatch(TEST_TOKEN, 'batch')
  await client.expirationSummary(TEST_TOKEN)
  await client.getExpirationSettings(TEST_TOKEN)
  await client.updateExpirationSettings(TEST_TOKEN, { warningDays: 8, tenantId: 'ignored' })
  assert.deepEqual(requests, [
    ['GET', '/api/identity/me', null],
    ['POST', '/api/expiration/batches', batch],
    ['GET', '/api/expiration/batches?limit=11&offset=10&productId=product&status=EXPIRED', null],
    ['GET', '/api/expiration/batches/batch', null],
    ['PUT', '/api/expiration/batches/batch', details],
    ['POST', '/api/expiration/batches/batch/close', {}],
    ['GET', '/api/expiration/summary', null],
    ['GET', '/api/expiration/settings', null],
    ['PUT', '/api/expiration/settings', { warningDays: 8 }],
  ])
})

const profile = { userId: 'user', tenantId: 'tenant', role: 'OWNER' }
function login(overrides = {}) {
  const payload = Buffer.from(JSON.stringify({
    sub: profile.userId, tenant_id: profile.tenantId, exp: Math.floor(Date.now() / 1000) + 60,
    scope: 'catalog.read catalog.write inventory.read inventory.write expiration.read expiration.write',
    ...overrides,
  })).toString('base64url')
  return { tokenType: 'Bearer', expiresIn: 60, accessToken: 'test.' + payload + '.test' }
}

test('the UI respects both role and granted scopes, and rejects invalid session metadata', () => {
  for (const role of ['OWNER', 'MANAGER', 'VIEWER']) {
    const session = createSession(login(), { ...profile, role }, assert.fail)
    try {
      assert.equal(session.can('expiration.read'), true)
      assert.equal(session.can('catalog.write'), role === 'OWNER')
      assert.equal(session.can('expiration.write'), role !== 'VIEWER')
      assert.equal(session.can('inventory.write'), role !== 'VIEWER')
    } finally { session.dispose() }
  }
  const limited = createSession(login({ scope: 'catalog.read' }), profile, assert.fail)
  assert.equal(limited.can('expiration.write'), false)
  limited.dispose()
  for (const claims of [{ exp: 0 }, { tenant_id: 'another' }, { sub: 'another' }]) {
    assert.throws(() => createSession(login(claims), profile, assert.fail), { status: 401 })
  }
})

test('403 keeps the session active, 401 expires it once and stops future calls', async () => {
  let expired = 0
  let calls = 0
  const session = createSession(login(), profile, () => expired++, async () =>
    new Response(null, { status: ++calls === 1 ? 403 : 401 }))
  await assert.rejects(session.api.listBatches(session.token), { status: 403 })
  assert.equal(expired, 0)
  await assert.rejects(session.api.listBatches(session.token), { status: 401 })
  assert.equal(expired, 1)
  await assert.rejects(session.api.listBatches(session.token), { name: 'AbortError' })
  assert.equal(calls, 2)
})

test('logout discards late native responses without ending a subsequent session', async () => {
  const deferred = Promise.withResolvers()
  const session = createSession(login(), profile, assert.fail, () => deferred.promise)
  const pending = session.api.listBatches(session.token)
  session.dispose()
  deferred.resolve(new Response(null, { status: 401 }))
  await assert.rejects(pending, { name: 'AbortError' })
})

test('restoration retains the original expiration and requires a matching profile', () => {
  const exp = Math.floor(Date.now() / 1000) + 30
  const { accessToken } = login({ exp, scope: 'catalog.read' })
  assert.equal(tokenExpiresAt(accessToken), exp * 1000)
  const session = createSession(accessToken, profile, assert.fail)
  try {
    assert.equal(session.can('catalog.read'), true)
    assert.equal(session.can('catalog.write'), false)
  } finally { session.dispose() }

  for (const token of ['', 'malformed', login({ exp: 0 }).accessToken]) {
    assert.throws(() => tokenExpiresAt(token), { status: 401 })
  }
  assert.throws(() => createSession(accessToken, { ...profile, tenantId: 'other' }, assert.fail),
    { status: 401 })
})
