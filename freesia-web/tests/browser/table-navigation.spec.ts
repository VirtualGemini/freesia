import { expect, signIn, test } from './fixtures'

test.beforeEach(({ api }) => {
  signIn(
    api,
    ['system:mail-record:query', 'system:log:login:query'],
    [
      {
        path: '/mail',
        name: 'MailManagement',
        component: '/index/index',
        meta: { title: '邮箱管理' },
        children: [
          {
            path: 'mail-record',
            name: 'MailRecord',
            component: '/config/mail-record',
            meta: { title: '发送记录', keepAlive: true }
          }
        ]
      },
      {
        path: '/log',
        name: 'LogManagement',
        component: '/index/index',
        meta: { title: '日志管理' },
        children: [
          {
            path: 'login',
            name: 'LoginLog',
            component: '/system/log/login',
            meta: { title: '登录日志', keepAlive: true }
          }
        ]
      }
    ]
  )
  const ids = Array.from({ length: 20 }, (_, i) => String(i + 1))
  api.set('GET /api/mail-record/page', {
    records: ids.map((id) => ({
      id,
      accountName: 'sender-' + 'x'.repeat(48) + '@example.test',
      targets: [],
      result: 'SMTP_ACCEPTED',
      purpose: 'LOGIN_CODE'
    })),
    page: 1,
    size: 20,
    total: 20
  })
  api.set('GET /api/log/login/filter-options', {})
  api.set('GET /api/log/login/list', {
    records: ids.map((id) => ({ id, username: 'operator', result: 1 })),
    current: 1,
    size: 20,
    total: 55555
  })
})

test('a cached list starts below the sticky header after leaving scrolled send records', async ({
  page
}) => {
  await page.setViewportSize({ width: 390, height: 690 })
  await page.goto('/#/log/login')
  const first = page.locator('.el-table__row').first()
  await expect(first).toContainText('operator')
  await page.goto('/#/mail/mail-record')
  await expect(first).toContainText('sender-')
  await page.evaluate(() => window.scrollTo(0, 400))
  expect(await page.evaluate(() => window.scrollY)).toBeGreaterThan(0)
  await page.locator('#app-header').getByText('登录日志', { exact: true }).click()
  await expect(first).toContainText('operator')
  await expect(page.locator('.freesia-page-view')).not.toHaveClass(/enter-active/)
  expect(await page.evaluate(() => window.scrollY)).toBe(0)
  await expect(first).toBeInViewport()
})

test('back navigation releases the fullscreen table scroll lock', async ({ page }) => {
  await page.setViewportSize({ width: 810, height: 380 })
  await page.goto('/#/log/login')
  const first = page.locator('.el-table__row').first()
  await expect(first).toContainText('operator')
  await page.goto('/#/mail/mail-record')
  await expect(first).toContainText('sender-')
  await expect(page.locator('.freesia-page-view')).not.toHaveClass(/enter-active/)
  const buttons = page.locator('#freesia-table-header .button')
  await buttons.nth(3).click()
  await expect(page.locator('body')).toHaveCSS('overflow', 'hidden')
  await buttons.first().click()
  await expect(page.locator('.freesia-search-region')).toBeVisible()
  await expect(page.locator('.freesia-search-region')).toHaveCSS('opacity', '1')
  const pager = page.locator('.el-pagination')
  await pager.scrollIntoViewIfNeeded()
  await expect(pager).toBeInViewport({ ratio: 0.99 })
  await page.goBack()
  await expect(first).toContainText('operator')
  await expect(page.locator('body')).not.toHaveCSS('overflow', 'hidden')
  await page.goForward()
  await expect(first).toContainText('sender-')
  await expect(page.locator('.el-full-screen')).toHaveCount(0)
})

test('wide sender columns retain their scroll range until send records leave', async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 835 })
  await page.goto('/#/mail/mail-record')
  await expect(page.locator('.el-table__row').first()).toContainText('sender-')
  const body = page.locator('.el-table__body-wrapper .el-scrollbar__wrap')
  await body.evaluate((el) => (el.scrollLeft = el.scrollWidth))
  const start = await body.evaluate((el) => el.scrollLeft)
  expect(start).toBeGreaterThan(0)
  const minimum = await body.evaluate(async (el) => {
    let left = el.scrollLeft
    location.hash = '/log/login'
    while (el.isConnected) {
      left = Math.min(left, el.scrollLeft)
      await new Promise(requestAnimationFrame)
    }
    return left
  })
  expect(minimum).toBe(start)
  await expect(page.locator('.el-table__row').first()).toContainText('operator')
})

test('table and pager fit the destination card with many pages and expanded search', async ({
  page
}) => {
  await page.setViewportSize({ width: 641, height: 480 })
  await page.goto('/#/mail/mail-record')
  await expect(page.locator('.el-table__row').first()).toContainText('sender-')
  await page.goto('/#/log/login')
  await expect(page.locator('.el-table__row').first()).toContainText('operator')
  const pager = page.locator('.el-pagination')
  await expect(pager).toBeInViewport({ ratio: 0.99 })
  await page.locator('#freesia-table-header .button').first().click()
  const search = page.locator('.freesia-search-region')
  await expect(search).toBeVisible()
  await expect(search).toHaveCSS('opacity', '1')
  await pager.scrollIntoViewIfNeeded()
  await expect(pager).toBeInViewport({ ratio: 0.99 })
  await expect
    .poll(() =>
      pager.evaluate((el) => {
        const card = el.closest('.el-card__body')!
        const bounds = card.getBoundingClientRect()
        const table = card.querySelector('.el-table')!.getBoundingClientRect()
        const rect = el.getBoundingClientRect()
        return (
          rect.left >= bounds.left &&
          rect.right <= bounds.right &&
          rect.bottom <= bounds.bottom &&
          rect.top >= table.bottom &&
          table.height > 0
        )
      })
    )
    .toBe(true)
})

test('missing log values preserve the list and detail layout', async ({ page, api }) => {
  const record = { id: '1', username: 'operator', result: 1, eventType: 'LOGIN' }
  api.set('GET /api/log/login/list', {
    records: [record, { ...record, id: '2', accountId: '123' }],
    current: 1,
    size: 20,
    total: 2
  })
  api.set('GET /api/log/login/1', record)
  await page.goto('/#/log/login')
  const rows = page.locator('.el-table__row')
  await expect(rows).toHaveCount(2)
  const heights = await rows.evaluateAll((items) => items.map((el) => el.clientHeight))
  expect.soft(heights[0]).toBe(heights[1])
  const empty = rows.first().locator('td > .cell').filter({ hasText: /^$/ }).first()
  await expect.soft(empty).toBeVisible()
  await rows.first().getByRole('button', { name: '更多' }).hover()
  await page.getByRole('menuitem', { name: '日志详情' }).click()
  const fields = page.locator('.log-detail-drawer .detail-list:visible .detail-value')
  await expect(fields.nth(1)).toHaveText('')
  const filledHeight = await fields.first().evaluate((el) => el.clientHeight)
  expect(filledHeight).toBeGreaterThan(0)
  await expect(fields.nth(1)).toHaveJSProperty('clientHeight', filledHeight)
})

test('sent messages reuse only the adjacent boundary and reset it after local sorts', async ({
  page,
  api
}) => {
  const fixture = api.get('GET /api/mail-record/page') as { records: object[] }
  const calls: Array<[number, string | null]> = []
  await page.route('**/api/mail-record/page?*', async (route) => {
    const params = new URL(route.request().url()).searchParams
    const number = Number(params.get('page'))
    calls.push([number, params.get('cursor')])
    await route.fulfill({
      json: {
        code: 200,
        msg: 'OK',
        data: {
          page: number,
          size: 20,
          total: 120,
          pages: 6,
          nextCursor: number < 6 ? 'after-' + number : null,
          records: fixture.records.map((row) => ({ ...row, accountName: 'page-' + number }))
        }
      }
    })
  })
  await page.goto('/#/mail/mail-record')
  const first = page.locator('.el-table__row').first()
  await expect(first).toContainText('page-1')
  const select = async (number: number) => {
    await page.locator('.el-pager').getByText(String(number), { exact: true }).click()
    await expect(first).toContainText('page-' + number)
  }
  await select(2)
  await select(4)
  await select(5)
  await page.locator('.el-table__header th.is-sortable').first().click()
  await select(6)
  await select(2)
  expect(calls).toEqual([
    [1, null],
    [2, 'after-1'],
    [4, null],
    [5, 'after-4'],
    [6, null],
    [2, null]
  ])
})
