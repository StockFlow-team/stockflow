import test from 'node:test'
import assert from 'node:assert/strict'

import {
  ApiError,
  createApiRequest,
} from '../src/api.ts'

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
