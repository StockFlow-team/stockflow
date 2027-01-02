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

  for (const path of ['//example.org', 'products', '', '.example.org', '@example.org']) {
    await assert.rejects(
      () => request('catalog', path, { token: TEST_TOKEN }),
      /Invalid API path/,
    )
  }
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

test('sends the Monitoring, Alerts, Notifications and Replenishment operations', async () => {
  const requests = []
  const client = createStockFlowClient('', async (path, options) => {
    assert.equal(options.headers.get('Authorization'), 'Bearer ' + TEST_TOKEN)
    const method = options.method ?? 'GET'
    requests.push([method, path, options.body ? JSON.parse(options.body) : null])
    if (method === 'DELETE') return new Response(null, { status: 204 })
    return Response.json(/\/(rules|targets)\?/.test(path) ? [] : { lowStockThreshold: 7 })
  })
  assert.deepEqual(await client.loadThresholds(TEST_TOKEN), { lowStockThreshold: 7, rules: [] })
  await client.updateMonitoringSettings(TEST_TOKEN, { lowStockThreshold: 0, tenantId: 'ignored' })
  await client.saveRule(TEST_TOKEN, 'product', { lowStockThreshold: 3, updatedAt: 'ignored' })
  assert.equal(await client.deleteRule(TEST_TOKEN, 'product'), undefined)
  await client.listAlerts(TEST_TOKEN, { status: 'OPEN', limit: 11, offset: 10 })
  await client.alertSummary(TEST_TOKEN)
  await client.acknowledgeAlert(TEST_TOKEN, 'alert')
  await client.getNotificationSettings(TEST_TOKEN)
  await client.updateNotificationSettings(TEST_TOKEN, { recipientEmail: null, enabled: false, updatedAt: 'ignored' })
  await client.listDeliveries(TEST_TOKEN, 10)
  await client.getReplenishmentSettings(TEST_TOKEN)
  await client.updateReplenishmentSettings(TEST_TOKEN, { targetStock: 40 })
  await client.listTargets(TEST_TOKEN)
  await client.saveTarget(TEST_TOKEN, 'product', { targetStock: 50 })
  await client.deleteTarget(TEST_TOKEN, 'product')
  await client.listSuggestions(TEST_TOKEN, { status: 'PENDING', limit: 11, offset: 0 })
  await client.decideSuggestion(TEST_TOKEN, 'suggestion', 'accept')
  await client.decideSuggestion(TEST_TOKEN, 'suggestion', 'dismiss')
  assert.deepEqual(requests, [
    ['GET', '/api/monitoring/settings', null],
    ['GET', '/api/monitoring/rules?limit=100&offset=0', null],
    ['PUT', '/api/monitoring/settings', { lowStockThreshold: 0 }],
    ['PUT', '/api/monitoring/rules/product', { lowStockThreshold: 3 }],
    ['DELETE', '/api/monitoring/rules/product', null],
    ['GET', '/api/alerts?limit=11&offset=10&status=OPEN', null],
    ['GET', '/api/alerts/summary', null],
    ['POST', '/api/alerts/alert/acknowledge', {}],
    ['GET', '/api/notifications/settings', null],
    ['PUT', '/api/notifications/settings', { recipientEmail: null, enabled: false }],
    ['GET', '/api/notifications?limit=10&offset=0', null],
    ['GET', '/api/replenishment/settings', null],
    ['PUT', '/api/replenishment/settings', { targetStock: 40 }],
    ['GET', '/api/replenishment/targets?limit=100&offset=0', null],
    ['PUT', '/api/replenishment/targets/product', { targetStock: 50 }],
    ['DELETE', '/api/replenishment/targets/product', null],
    ['GET', '/api/replenishment/suggestions?limit=11&offset=0&status=PENDING', null],
    ['POST', '/api/replenishment/suggestions/suggestion/accept', {}],
    ['POST', '/api/replenishment/suggestions/suggestion/dismiss', {}],
  ])
})

/** Serves `total` inventory rows by page. `move` can change them after each page. */
function inventoryClient(total, move = () => {}) {
  const rows = Array.from({ length: total }, (_, index) => ({ productId: `p${index}`, quantity: index }))
  const paths = []
  const client = createStockFlowClient('', async path => {
    paths.push(path)
    const query = new URL(path, 'https://local.test').searchParams
    const offset = Number(query.get('offset'))
    const page = rows.slice(offset, offset + Number(query.get('limit')))
    const response = Response.json(page)
    move(rows, offset)
    return response
  })
  return { client, paths }
}

test('loads every inventory page and stops at the offset limit of the service', async () => {
  for (const [total, pages, loaded] of [[0, 1, 0], [100, 2, 100], [250, 3, 250], [10250, 101, 10100]]) {
    const { client, paths } = inventoryClient(total)
    assert.equal((await client.listInventory(TEST_TOKEN)).length, loaded)
    assert.equal(paths.length, pages)
    assert.equal(paths.at(-1), `/api/inventory/items?limit=100&offset=${(pages - 1) * 100}`)
  }
})

test('keeps the latest row of a product that a movement repeats in the next page', async () => {
  const { client } = inventoryClient(150, (rows, offset) => {
    if (offset) return
    // An entry moves the first product to the end of the second page.
    const [first] = rows.splice(0, 1)
    rows.push({ ...first, quantity: 500 })
  })
  const items = await client.listInventory(TEST_TOKEN)
  assert.equal(new Set(items.map(item => item.productId)).size, items.length)
  assert.deepEqual(items.filter(item => item.productId === 'p0'), [{ productId: 'p0', quantity: 500 }])
})

/** Answers the requests of a workspace. `replace` maps a service to another answer. */
function workspaceClient(replace = {}) {
  const paths = []
  const client = createStockFlowClient('', async path => {
    paths.push(path)
    const service = path.split('/')[2]
    if (replace[service]) return replace[service]()
    if (path.startsWith('/api/monitoring/settings')) return Response.json({ lowStockThreshold: 25 })
    if (path.startsWith('/api/monitoring/rules')) return Response.json([{ productId: 'p', lowStockThreshold: 3 }])
    if (path.startsWith('/api/inventory/items')) return Response.json([{ productId: 'p', quantity: 1 }])
    return Response.json([])
  })
  return { client, paths }
}

test('the workspace includes the thresholds and only the most recent movements', async () => {
  const { client, paths } = workspaceClient()
  const { data, error } = await client.loadWorkspace(TEST_TOKEN, true)
  assert.equal(error, undefined)
  assert.deepEqual(data, {
    products: [], inventory: [{ productId: 'p', quantity: 1 }], movements: [],
    thresholds: { lowStockThreshold: 25, rules: [{ productId: 'p', lowStockThreshold: 3 }] },
  })
  assert.deepEqual(paths.filter(path => path.includes('movements')), ['/api/inventory/movements?limit=100&offset=0'])
})

test('the workspace loads without Monitoring, its permission or another service', async () => {
  const unavailable = () => new Response(null, { status: 503 })
  const down = await workspaceClient({ monitoring: unavailable }).client.loadWorkspace(TEST_TOKEN, true)
  assert.equal(down.error, undefined)
  assert.equal(down.data.thresholds, null)
  assert.equal(down.data.inventory.length, 1)

  const restricted = workspaceClient()
  assert.equal((await restricted.client.loadWorkspace(TEST_TOKEN, false)).data.thresholds, null)
  assert.equal(restricted.paths.some(path => path.includes('monitoring')), false)

  const partial = await workspaceClient({ catalog: unavailable }).client.loadWorkspace(TEST_TOKEN, true)
  assert.equal(partial.error.status, 503)
  assert.equal('products' in partial.data, false)
  assert.equal(partial.data.inventory.length, 1)
})

test('the workspace does not wait for a Monitoring that never answers', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const { client } = workspaceClient({ monitoring: () => new Promise(() => {}) })
  const workspace = client.loadWorkspace(TEST_TOKEN, true)
  t.mock.timers.tick(5000)
  const { data, error } = await workspace
  assert.equal(error, undefined)
  assert.equal(data.thresholds, null)
  assert.equal(data.inventory.length, 1)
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

// The scopes of Role.java in Identity.
const newScopes = ['monitoring', 'alerts', 'notifications', 'replenishment']
  .flatMap(service => [`${service}.read`, `${service}.write`])

test('the new permissions follow the role, and an older token keeps only its own', () => {
  const scope = ['catalog.read', 'inventory.read', 'inventory.write', ...newScopes].join(' ')
  for (const role of ['OWNER', 'MANAGER', 'VIEWER']) {
    const current = createSession(login({ scope }), { ...profile, role }, assert.fail)
    const older = createSession(login(), { ...profile, role }, assert.fail)
    try {
      for (const permission of newScopes) {
        assert.equal(current.can(permission), role !== 'VIEWER' || permission.endsWith('.read'))
        assert.equal(older.can(permission), false)
      }
      assert.equal(older.can('inventory.read'), true)
      assert.equal(older.can('expiration.read'), true)
    } finally {
      current.dispose()
      older.dispose()
    }
  }
})

test('403 and 429 keep the session active, 401 expires it once and stops future calls', async () => {
  let expired = 0
  const statuses = [403, 429, 401]
  const session = createSession(login(), profile, () => expired++, async () =>
    new Response(null, { status: statuses.shift() }))
  await assert.rejects(session.api.listBatches(session.token), { status: 403 })
  await assert.rejects(session.api.listBatches(session.token),
    { status: 429, message: 'Too many requests. Please try again.' })
  assert.equal(expired, 0)
  await assert.rejects(session.api.listBatches(session.token), { status: 401 })
  assert.equal(expired, 1)
  await assert.rejects(session.api.listBatches(session.token), { name: 'AbortError' })
  assert.deepEqual(statuses, [])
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
