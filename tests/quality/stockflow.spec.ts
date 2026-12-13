
import { test, expect } from '@playwright/test'

if (process.env.STOCKFLOW_BROWSER === 'chrome') test.use({ channel: 'chrome' })

const baseUrl = process.env.STOCKFLOW_BASE_URL!
if (!/^http:\/\/127\.0\.0\.1:\d{1,5}$/.test(baseUrl)) {
  throw new Error('The browser workflow requires a local StockFlow stack.')
}

test('Complete StockFlow inventory workflow', async ({ page }) => {
  test.setTimeout(90_000)

  const sku = `E2E-${Date.now()}`
  const product = `Coffee ${Date.now()}`

  await page.goto(baseUrl)

  const email = `stf40-${crypto.randomUUID()}@example.com`
  const password = crypto.randomUUID()
  const button = (name: string) => page.getByRole('button', { name, exact: true })
  // Keep generated secrets out of Playwright action titles and HTML reports.
  async function enterPassword() {
    await page.locator('input[type=password]').evaluateAll((inputs, value) => {
      const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')!.set!
      for (const field of inputs) {
        setter.call(field, value)
        field.dispatchEvent(new Event('input', { bubbles: true }))
      }
    }, password)
  }

  async function signIn() {
    await page.getByLabel(/^Correo electrónico/).fill(email)
    await enterPassword()
    const me = page.waitForResponse(response => response.url().endsWith('/api/identity/me'))
    await button('Iniciar sesión').click()
    expect((await me).status()).toBe(200)
    await expect(page.getByRole('heading', { name: 'Panel principal', exact: true })).toBeVisible()
  }

  await expect(page.getByText('StockFlow', { exact: true })).toBeVisible()
  await button('Crear una cuenta').click()
  await page.getByLabel(/^Nombre para mostrar/).fill('StockFlow Test')
  await page.getByLabel(/^Correo electrónico/).fill(email)
  await enterPassword()
  await button('Crear cuenta').click()
  await expect(page.getByText(/Cuenta creada/)).toBeVisible()
  await signIn()

  // Product registration
  await page.getByRole('button', {
    name: 'Productos',
    exact: true,
  }).click()

  await page.getByLabel('SKU').fill(sku)
  await page.getByLabel('Nombre del producto').fill(product)
  await page.getByLabel('Categoría').fill('Beverages')
  await page.getByLabel('Descripción').fill('E2E validation')

  await page.getByRole('button', {
    name: 'Crear producto',
  }).click()

  await expect(page.getByRole('row').filter({
    hasText: sku,
  })).toBeVisible()

  // Stock entry
  await page.getByRole('button', {
    name: 'Movimientos',
    exact: true,
  }).click()

  await page.getByRole('combobox', {
    name: /^Producto/,
  }).click()

  await page.getByRole('option', {
    name: new RegExp(sku),
  }).click()

  await page.getByLabel('Cantidad').fill('20')

  await page.getByRole('button', {
    name: 'Registrar movimiento',
  }).click()

  await expect(page.getByText(
    'Movimiento de inventario registrado.',
    { exact: true },
  )).toBeVisible()

  // Verify entry
  await page.getByRole('button', {
    name: 'Inventario',
    exact: true,
  }).click()

  const row = page.getByRole('row').filter({
    hasText: sku,
  })

  await expect(row.getByRole('cell', {
    name: '20',
    exact: true,
  })).toBeVisible()

  // Stock withdrawal
  await page.getByRole('button', {
    name: 'Movimientos',
    exact: true,
  }).click()

  await page.getByRole('combobox', {
    name: /Tipo de movimiento/,
  }).click()

  await page.getByRole('option', {
    name: 'Salida',
  }).click()

  await page.getByLabel('Cantidad').fill('15')

  await page.getByRole('button', {
    name: 'Registrar movimiento',
  }).click()

  await expect(page.getByText(
    'Movimiento de inventario registrado.',
    { exact: true },
  )).toBeVisible()

  // Verify final balance
  await page.getByRole('button', {
    name: 'Inventario',
    exact: true,
  }).click()

  await expect(row.getByRole('cell', {
    name: '5',
    exact: true,
  })).toBeVisible()

  await expect(row.getByText('Stock bajo', {
    exact: true,
  })).toBeVisible()

  // Verify low-stock view
  await page.getByRole('button', {
    name: 'Stock bajo',
    exact: true,
  }).click()

  await expect(page.getByRole('row').filter({
    hasText: sku,
  })).toBeVisible()

  // Exercise the inclusive warning window using the service's reference date.
  const summary = page.waitForResponse(response => response.url().endsWith('/api/expiration/summary'))
  await button('Caducidades').click()
  const { asOf, warningDays } = await (await summary).json()
  expect(warningDays).toBe(7)
  const date = new Date(asOf + 'T00:00:00Z')
  date.setUTCDate(date.getUTCDate() + 8)
  const code = `LOT-${sku}`
  await button('Nuevo lote').click()
  const dialog = page.getByRole('dialog')
  await dialog.getByRole('combobox').fill(sku)
  await page.getByRole('option', { name: new RegExp(sku) }).click()
  await dialog.getByLabel(/^Código de lote/).fill(code)
  await dialog.getByLabel(/^Fecha de caducidad/).fill(date.toISOString().slice(0, 10))
  await button('Registrar lote').click()
  const batch = page.getByRole('article').filter({ hasText: code })
  await expect(batch.getByText('Vigente', { exact: true })).toBeVisible()
  await page.getByLabel(/^Días de aviso/).fill('8')
  await button('Guardar plazo').click()
  await expect(batch.getByText('Próximo a caducar')).toBeVisible()
  await expect(page.getByText(/Aviso con 8 días de anticipación/)).toBeVisible()

  // Restore the session and tenant data through Identity after a real page reload.
  await button('Panel principal').click()
  const profile = page.waitForResponse(response => response.url().endsWith('/api/identity/me'))
  await page.reload()
  expect((await profile).status()).toBe(200)
  await expect(page.getByRole('heading', { name: 'Panel principal' })).toBeVisible()
  await expect(row.getByRole('cell', { name: '5', exact: true })).toBeVisible()

  // A failed validation must neither expose cached data nor force a new login.
  await page.route('**/api/identity/me', route => route.fulfill({ status: 503 }), { times: 1 })
  await page.reload()
  await expect(button('Reintentar')).toBeVisible()
  await expect(page.getByLabel(/^Correo electrónico/)).toHaveCount(0)
  await expect(row).toHaveCount(0)
  await button('Reintentar').click()
  await expect(row.getByRole('cell', { name: '5', exact: true })).toBeVisible()

  // Session termination
  await page.getByRole('button', {
    name: 'Cerrar sesión',
    exact: true,
  }).click()

  await expect(page.getByLabel(/^Correo electrónico/)).toBeVisible()
  await expect(batch).toHaveCount(0)
  await page.reload()
  await expect(button('Iniciar sesión')).toBeVisible()
  await expect(row).toHaveCount(0)
  await signIn()
  await button('Inventario').click()
  await expect(row.getByRole('cell', { name: '5', exact: true })).toBeVisible()
  await button('Caducidades').click()
  await expect(batch.getByText('Próximo a caducar')).toBeVisible()
  await batch.getByText('Detalles').click()
  await expect(dialog.getByText(code)).toBeVisible()
  await button('Listo').click()

  // Advance time only in the next document, after the current page's visibility check.
  await page.addInitScript(() => {
    const now = Date.now
    Date.now = () => now() + 2 * 60 * 60 * 1000
  })
  await page.reload()
  await expect(page.getByText('Tu sesión ha caducado. Inicia sesión nuevamente.')).toBeVisible()
  await expect(button('Iniciar sesión')).toBeVisible()
  await page.reload()
  await expect(button('Iniciar sesión')).toBeVisible()
  await expect(page.getByRole('alert')).toHaveCount(0)
})
