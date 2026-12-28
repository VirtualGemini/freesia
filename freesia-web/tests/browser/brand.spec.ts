import { authorize, expect, test } from './fixtures'

const initial = {
  revision: 3,
  values: {
    system: 'Orchid',
    systemEn: 'Orchid Admin',
    title: 'Orchid Console',
    lightColor: '#197392'
  }
}
const endpoint = '/api/settings/brand'
test('published brand applies before login without opening the settings API', async ({
  page,
  api
}) => {
  api.set('GET /api/brand', {
    revision: 4,
    values: {
      ...initial.values,
      headline: 'Welcome',
      showIllustration: 'false',
      copyright: 'Orchid Inc.'
    }
  })
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.goto('/#/auth/login')
  await expect(page.locator('.login-left-view .title')).toHaveText('Orchid')
  await expect(page.locator('.text-wrap h1')).toHaveText('Welcome')
  await expect(page.locator('.left-img')).toHaveCount(0)
  await expect(page.locator('footer')).toContainText('Orchid Inc.')
  await expect(page).toHaveTitle(/Orchid Console$/)
  await expect(page.locator('html')).toHaveCSS('--el-color-primary', '#197392')
})

test('query-only settings support previews but do not offer changes', async ({ page, api }) => {
  const url = authorize(api, '/settings/brand-settings', 'settings:brand:query')
  api.set('GET ' + endpoint, initial)
  await page.goto(url)
  await expect(page.locator('.brand-grid input').first()).toHaveAttribute('readonly', '')
  await expect(page.locator('.brand-actions button')).toHaveCount(1)
  await page.getByRole('tab', { name: '品牌标识' }).click()
  await expect(page.locator('input[type=file]')).toHaveCount(0)
})

test('preview and reset stay in the draft and only the saved tab is published', async ({
  page,
  api
}) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET ' + endpoint, initial)
  api.set('PUT ' + endpoint, {
    revision: 4,
    values: { ...initial.values, system: 'Garden', title: 'Garden' }
  })
  await page.goto(url)
  const grid = page.locator('.brand-grid')
  const system = grid.getByRole('textbox').nth(1)
  await system.fill('Garden')
  await grid.getByRole('textbox').nth(3).fill('Garden')
  await page.getByRole('button', { name: '预览', exact: true }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.locator('.frame')).toContainText('Garden')
  await dialog.locator('.viewport-switch button').last().click()
  await expect(dialog.locator('.frame')).toHaveCSS('width', '360px')
  await page.keyboard.press('Escape')
  await expect(dialog).not.toBeVisible()
  await expect(page).toHaveTitle(/Orchid Console$/)
  await page.getByRole('tab', { name: '登录页面' }).click()
  await grid.getByRole('textbox').first().fill('Welcome')
  await page.getByRole('tab', { name: '基础信息' }).click()
  const save = page.waitForRequest('**' + endpoint)
  await page.locator('.brand-actions .el-button--primary').click()
  expect((await save).postDataJSON()).toEqual({
    revision: 3,
    fields: { system: 'Garden', title: 'Garden' },
    images: {}
  })
  await expect(page).toHaveTitle(/Garden$/)
  await page.getByRole('button', { name: '恢复默认' }).click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(system).toHaveValue('')
  await expect(page).toHaveTitle(/Garden$/)
  await page.getByRole('tab', { name: '登录页面' }).click()
  await expect(grid.getByRole('textbox').first()).toHaveValue('Welcome')
  await grid
    .locator('input[type=file]')
    .first()
    .setInputFiles({
      name: 'test.svg',
      mimeType: 'image/svg+xml',
      buffer: Buffer.from(
        '<svg xmlns="http://www.w3.org/2000/svg" width="20" height="10"><rect width="20" height="10"/></svg>'
      )
    })
  await expect(grid.locator('.brand-art img').first()).toHaveAttribute(
    'src',
    /^data:image\/png;base64,/
  )
})

test('a stale save preserves the draft until an explicit reload', async ({ page, api }) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET ' + endpoint, initial)
  await page.goto(url)
  const name = page.locator('.brand-grid').getByRole('textbox').nth(1)
  await name.fill('My draft')
  await page.route('**' + endpoint, (route) =>
    route.request().method() === 'PUT'
      ? route.fulfill({
          status: 409,
          headers: { 'X-Trace-ID': 'browser-fixture' },
          json: { code: 409, msg: 'Conflict', data: null }
        })
      : route.fallback()
  )
  const save = page.locator('.brand-actions .el-button--primary')
  await save.click()
  await expect(save).toBeDisabled()
  await expect(name).toHaveValue('My draft')
  api.set('GET ' + endpoint, { revision: 4, values: { system: 'Other edit' } })
  await page.getByRole('button', { name: '重新加载' }).click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(name).toHaveValue('Other edit')
  await expect(save).toBeEnabled()
})

test('personal accents survive a branded login and language changes', async ({ page, api }) => {
  api.set('GET /api/brand', initial)
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.goto('/#/auth/login')
  await page.locator('.palette-btn').hover()
  await page.locator('.color-dot[aria-label="#5D87FF"]').click()
  await expect(page.locator('html')).toHaveCSS('--el-color-primary', '#5D87FF')
  await page.reload()
  await page.locator('.language-btn').click()
  await page.getByText('English', { exact: true }).click()
  await expect(page.locator('.login-left-view .title')).toHaveText('Orchid Admin')
  await expect(page.locator('html')).toHaveCSS('--el-color-primary', '#5D87FF')
})
