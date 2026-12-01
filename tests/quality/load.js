
import http from 'k6/http'
import { check, sleep } from 'k6'

export const options = {
  vus: 5,
  duration: '30s',

  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<1000'],
    checks: ['rate==1'],
  },
}

const baseUrl = __ENV.STOCKFLOW_BASE_URL

const params = {
  headers: {
    Authorization: `Bearer ${__ENV.CI_READ_TOKEN}`,
    Accept: 'application/json',
  },
  timeout: '10s',
}

export default function () {
  const catalog = http.get(
    `${baseUrl}/api/catalog/products`,
    params,
  )

  check(catalog, {
    'catalog returns HTTP 200': (r) => r.status === 200,
    'catalog returns JSON': (r) =>
      (r.headers['Content-Type'] || '').includes('json'),
  })

  const inventory = http.get(
    `${baseUrl}/api/inventory/items`,
    params,
  )

  check(inventory, {
    'inventory returns HTTP 200': (r) => r.status === 200,
    'inventory returns JSON': (r) =>
      (r.headers['Content-Type'] || '').includes('json'),
  })

  sleep(1)
}

export function handleSummary(data) {
  return {
    [__ENV.K6_REPORT]: JSON.stringify(data, null, 2),
    stdout: JSON.stringify(data.metrics, null, 2) + '\n',
  }
}
