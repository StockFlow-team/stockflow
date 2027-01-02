
import { test, expect, type Page } from '@playwright/test'

if (process.env.STOCKFLOW_BROWSER === 'chrome') test.use({ channel: 'chrome' })

const baseUrl = process.env.STOCKFLOW_BASE_URL!
if (!/^http:\/\/127\.0\.0\.1:\d{1,5}$/.test(baseUrl)) {
  throw new Error('The browser workflow requires a local StockFlow stack.')
}

function account(page: Page) {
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

  async function register() {
    await expect(page.getByText('StockFlow', { exact: true })).toBeVisible()
    await button('Crear una cuenta').click()
    await page.getByLabel(/^Nombre para mostrar/).fill('StockFlow Test')
    await page.getByLabel(/^Correo electrónico/).fill(email)
    await enterPassword()
    await button('Crear cuenta').click()
    await expect(page.getByText(/Cuenta creada/)).toBeVisible()
  }

  async function signIn() {
    await page.getByLabel(/^Correo electrónico/).fill(email)
    await enterPassword()
    const me = page.waitForResponse(response => response.url().endsWith('/api/identity/me'))
    await button('Iniciar sesión').click()
    expect((await me).status()).toBe(200)
    await expect(page.getByRole('heading', { name: 'Panel principal', exact: true })).toBeVisible()
  }

  return { button, register, signIn }
}

test('Complete StockFlow inventory workflow', async ({ page }) => {
  test.setTimeout(90_000)

  const sku = `E2E-${Date.now()}`
  const product = `Coffee ${Date.now()}`

  await page.goto(baseUrl)

  const { button, register, signIn } = account(page)

  await register()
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

test('Low stock reaches Alertas, Reposición and the email without a reload', async ({ page }) => {
  test.setTimeout(180_000)
  // The page refreshes every 15 seconds.
  const live = { timeout: 45_000 }
  const { button, register, signIn } = account(page)
  const sku = `E2E-${Date.now()}`
  const row = page.getByRole('row').filter({ hasText: sku })
  const article = page.getByRole('article').filter({ hasText: sku })

  await page.goto(baseUrl)
  await register()
  await signIn()

  // The recipient must exist before the withdrawal.
  const email = page.getByRole('region', { name: 'Avisos por correo' })
  await button('Configuración').click()
  await email.getByLabel(/^Destinatario/).fill(`stf46-${crypto.randomUUID()}@example.com`)
  await email.getByLabel('Enviar avisos por correo').check()
  await email.getByRole('button', { name: 'Guardar' }).click()
  await expect(email.getByText('Avisos por correo actualizados.')).toBeVisible()

  await button('Productos').click()
  await page.getByLabel('SKU').fill(sku)
  await page.getByLabel('Nombre del producto').fill(`Tea ${sku}`)
  await page.getByLabel('Categoría').fill('Beverages')
  await button('Crear producto').click()
  await expect(row).toBeVisible()

  async function move(type: string, quantity: string) {
    await button('Movimientos').click()
    await page.getByRole('combobox', { name: /^Producto/ }).click()
    await page.getByRole('option', { name: new RegExp(sku) }).click()
    await page.getByRole('combobox', { name: /Tipo de movimiento/ }).click()
    await page.getByRole('option', { name: type }).click()
    await page.getByLabel('Cantidad').fill(quantity)
    const saved = page.waitForResponse(response => response.request().method() === 'POST' &&
      response.url().endsWith('/api/inventory/movements'))
    await button('Registrar movimiento').click()
    expect((await saved).status()).toBe(201)
    await expect(page.getByText('Movimiento de inventario registrado.', { exact: true })).toBeVisible()
  }

  async function openAlerts() {
    await page.getByRole('button', { name: /^Alertas/ }).click()
  }

  await move('Entrada', '20')
  await openAlerts()
  await expect(page.getByText('No se encontraron registros.')).toBeVisible()
  await move('Salida', '15')

  // The alert and its count appear by themselves.
  await openAlerts()
  await expect(article.getByText('Abierta', { exact: true })).toBeVisible(live)
  await expect(article.getByText('Cantidad: 5 · Umbral: 10')).toBeVisible()
  await expect(button('Alertas (1)')).toBeVisible(live)
  await article.getByRole('button', { name: 'Reconocer' }).click()
  await expect(article.getByText('Reconocida', { exact: true })).toBeVisible()
  await expect(article.getByRole('button')).toHaveCount(0)
  await expect(button('Alertas')).toBeVisible()

  // Accepting records the decision. The entry is only prepared.
  await button('Reposición').click()
  await expect(article.getByText('Reponer 15', { exact: true })).toBeVisible(live)
  await article.getByRole('button', { name: 'Aceptar' }).click()
  await expect(page.getByText(/^Sugerencia aceptada/)).toBeVisible()
  await expect(article).toHaveCount(0)
  await button('Preparar entrada').click()
  await expect(page.getByRole('combobox', { name: /^Producto/ })).toContainText(sku)
  await expect(page.getByRole('combobox', { name: /Tipo de movimiento/ })).toContainText('Entrada')
  await expect(page.getByLabel('Cantidad')).toHaveValue('15')
  await button('Inventario').click()
  await expect(row.getByRole('cell', { name: '5', exact: true })).toBeVisible()
  await expect(row.getByRole('cell', { name: '10', exact: true })).toBeVisible()

  await button('Configuración').click()
  await expect(async () => {
    await button('Actualizar').click()
    await expect(article.getByText('Enviado', { exact: true })).toBeVisible({ timeout: 3_000 })
  }).toPass(live)

  // A lower default threshold takes the product out of low stock. An inclusive one returns it.
  const thresholds = page.getByRole('region', { name: 'Umbrales de stock bajo' })
  for (const [threshold, count] of [['4', 0], ['5', 1]] as const) {
    await button('Configuración').click()
    await thresholds.getByLabel(/^Umbral predeterminado/).fill(threshold)
    await thresholds.getByRole('button', { name: 'Guardar' }).click()
    await expect(thresholds.getByText('Umbral predeterminado actualizado.')).toBeVisible()
    await button('Stock bajo').click()
    await expect(page.getByText(new RegExp(`umbral predeterminado es de ${threshold} unidades`))).toBeVisible()
    await expect(row).toHaveCount(count)
  }
})
