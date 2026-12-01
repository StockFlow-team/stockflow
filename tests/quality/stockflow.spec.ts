
import { test, expect } from '@playwright/test'

const baseUrl = process.env.STOCKFLOW_BASE_URL!
const token = process.env.CI_ACCESS_TOKEN!

test('Complete StockFlow inventory workflow', async ({ page }) => {
  test.setTimeout(90_000)

  const sku = `E2E-${Date.now()}`
  const product = `Coffee ${Date.now()}`

  await page.goto(baseUrl)

  // Authorized access
  await expect(page.getByText('StockFlow', { exact: true }))
    .toBeVisible()

  await page.getByLabel(/Access Key|Access Token/).fill(token)

  await page.getByRole('button', {
    name: /^(Sign in|Access StockFlow)$/,
  }).click()

  await expect(page.getByRole('heading', {
    name: 'Dashboard',
    exact: true,
  })).toBeVisible()

  // Product registration
  await page.getByRole('button', {
    name: 'Products',
    exact: true,
  }).click()

  await page.getByLabel('SKU').fill(sku)
  await page.getByLabel('Product Name').fill(product)
  await page.getByLabel('Category').fill('Beverages')
  await page.getByLabel('Description').fill('E2E validation')

  await page.getByRole('button', {
    name: 'Create Product',
  }).click()

  await expect(page.getByRole('row').filter({
    hasText: sku,
  })).toBeVisible()

  // Stock entry
  await page.getByRole('button', {
    name: 'Stock Movements',
    exact: true,
  }).click()

  await page.getByRole('combobox', {
    name: /^Product/,
  }).click()

  await page.getByRole('option', {
    name: new RegExp(sku),
  }).click()

  await page.getByLabel('Quantity').fill('20')

  await page.getByRole('button', {
    name: 'Register Movement',
  }).click()

  await expect(page.getByText(
    'Stock movement registered.',
    { exact: true },
  )).toBeVisible()

  // Verify entry
  await page.getByRole('button', {
    name: 'Inventory',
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
    name: 'Stock Movements',
    exact: true,
  }).click()

  await page.getByRole('combobox', {
    name: /Movement Type/,
  }).click()

  await page.getByRole('option', {
    name: 'Stock Withdrawal (OUT)',
  }).click()

  await page.getByLabel('Quantity').fill('15')

  await page.getByRole('button', {
    name: 'Register Movement',
  }).click()

  await expect(page.getByText(
    'Stock movement registered.',
    { exact: true },
  )).toBeVisible()

  // Verify final balance
  await page.getByRole('button', {
    name: 'Inventory',
    exact: true,
  }).click()

  await expect(row.getByRole('cell', {
    name: '5',
    exact: true,
  })).toBeVisible()

  await expect(row.getByText('Low Stock', {
    exact: true,
  })).toBeVisible()

  // Verify low-stock view
  await page.getByRole('button', {
    name: 'Low Stock',
    exact: true,
  }).click()

  await expect(page.getByRole('row').filter({
    hasText: sku,
  })).toBeVisible()

  // Session termination
  await page.getByRole('button', {
    name: 'Sign out',
    exact: true,
  }).click()

  await expect(page.getByLabel(
    /Access Key|Access Token/,
  )).toBeVisible()
})
