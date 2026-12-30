import type { Page } from '@playwright/test'
import { authorize, expect, signIn, test } from './fixtures'

const logs = [
  {
    path: 'login',
    label: '验证阶段',
    key: 'stage',
    value: 'mfa',
    name: 'LoginLog',
    title: '登录日志'
  },
  {
    path: 'operation',
    label: '模块',
    key: 'moduleName',
    value: 'role',
    name: 'OperationLog',
    title: '操作日志'
  },
  {
    path: 'api',
    label: 'HTTP 状态',
    key: 'httpStatus',
    value: '200',
    name: 'ApiLog',
    title: '访问日志'
  }
]

function optionsPath(kind: string) {
  return '/api/log/' + kind + (kind === 'api' ? '/http-statuses' : '/filter-options')
}

function row(username: string) {
  return { records: [{ id: '1', username, result: 1 }], current: 1, size: 20, total: 1 }
}

function observe(page: Page, path: string) {
  const lists: URLSearchParams[] = []
  const options: string[] = []
  page.on('request', (request) => {
    const { pathname, searchParams } = new URL(request.url())
    if (pathname === optionsPath(path)) options.push(pathname)
    if (pathname === '/api/log/' + path + '/list') lists.push(searchParams)
  })
  const buttons = page.locator('#freesia-table-header .button')
  return { lists, options, toggle: buttons.first(), refresh: buttons.nth(1) }
}

test.beforeEach(({ api }) => {
  signIn(
    api,
    logs.map(({ path }) => 'system:log:' + path + ':query'),
    [
      {
        path: '/log',
        name: 'LogManagement',
        component: '/index/index',
        meta: { title: '日志管理' },
        children: logs.map(({ path, name, title }) => ({
          path,
          name,
          component: '/system/log/' + path,
          meta: { title, keepAlive: true }
        }))
      }
    ]
  )
  for (const { path } of logs) {
    api.set('GET /api/log/' + path + '/list', row(path))
    api.set(
      'GET ' + optionsPath(path),
      path === 'api'
        ? [200]
        : {
            modules: path === 'operation' ? ['role'] : [],
            stages: path === 'login' ? ['mfa'] : [],
            outcomeCodes: ['OK']
          }
    )
  }
})

for (const { path, label, key, value } of logs) {
  const url = '/#/log/' + path
  const list = 'GET /api/log/' + path + '/list'
  test(
    path + ' skips filter options on collapsed entry, refresh and return',
    async ({ page, api }) => {
      const { lists, options, refresh } = observe(page, path)
      const first = page.locator('.el-table__row').first()
      const other = path === 'login' ? 'api' : 'login'
      await page.goto(url)
      await expect(first).toContainText(path)
      await expect(page.locator('.freesia-search-region')).toBeHidden()
      api.set(list, row('refreshed'))
      await refresh.click()
      await expect(first).toContainText('refreshed')
      await page.goto('/#/log/' + other)
      await expect(first).toContainText(other)
      api.set(list, row('returned'))
      await page.goBack()
      await expect(first).toContainText('returned')
      await expect(page.locator('.freesia-search-region')).toBeHidden()
      expect(lists).toHaveLength(3)
      for (const params of lists)
        expect(Object.fromEntries(params)).toEqual({ current: '1', size: '20' })
      expect(options).toHaveLength(0)
    }
  )

  test(
    path + ' loads on opening and keeps applied filters separate from a hidden draft',
    async ({ page, api }) => {
      const { lists, options, toggle, refresh } = observe(page, path)
      await page.goto(url)
      const bar = page.locator('.freesia-search-region')
      await toggle.click()
      if (path === 'login') await bar.locator('.filter-toggle').click()
      const select = bar
        .locator('.el-form-item')
        .filter({ has: page.getByText(label, { exact: true }) })
        .locator('.el-select')
      await select.click()
      await page.getByRole('option', { name: value, exact: true }).click()
      await bar.locator('.search-button').click()
      await expect.poll(() => lists.length).toBe(2)
      expect(lists[1].get(key)).toBe(value)
      expect(lists[1].get('__operationLogQuery')).toBe('true')
      const draft = bar.getByRole('textbox').first()
      await draft.fill('draft')
      await toggle.click()
      await expect(bar).toBeHidden()
      await toggle.click()
      await expect(draft).toHaveValue('draft')
      await expect(select).toContainText(value)
      expect(options).toHaveLength(1)
      await toggle.click()
      await expect(bar).toBeHidden()
      api.set(list, row('refreshed'))
      await refresh.click()
      await expect(page.locator('.el-table__row').first()).toContainText('refreshed')
      expect(lists).toHaveLength(3)
      expect(lists[2].get(key)).toBe(value)
      expect(lists[2].has('__operationLogQuery')).toBe(false)
      expect([...lists[2].values()]).not.toContain('draft')
      expect(options).toHaveLength(1)
      await toggle.click()
      await expect.poll(() => options.length).toBe(2)
      await expect(draft).toHaveValue('draft')
      await expect(select).toContainText(value)
    }
  )
}

test('linked filters load once and refresh on visible reload and cached return', async ({
  page,
  api
}) => {
  const { options, lists, refresh } = observe(page, 'operation')
  const first = page.locator('.el-table__row').first()
  await page.goto('/#/log/operation?traceId=linked')
  await expect(page.locator('.freesia-search-region')).toBeVisible()
  await expect(first).toContainText('operation')
  expect(lists[0].get('traceId')).toBe('linked')
  expect(options).toHaveLength(1)
  api.set('GET /api/log/operation/filter-options', {
    modules: ['account'],
    stages: [],
    outcomeCodes: []
  })
  await refresh.click()
  await page.locator('.freesia-search-region .el-select').first().click()
  await page.getByRole('option', { name: 'account', exact: true }).click()
  expect(options).toHaveLength(2)
  await page.goto('/#/log/login')
  await expect(first).toContainText('login')
  expect(options).toHaveLength(2)
  await page.goBack()
  await expect(first).toContainText('operation')
  await expect(page.locator('.freesia-search-region')).toBeVisible()
  await expect.poll(() => lists.length).toBe(3)
  await expect.poll(() => options.length).toBe(3)
})

test('a linked route cannot load filters without the matching query permission', async ({
  page,
  api
}) => {
  const url = authorize(api, '/system/log/api', 'system:log:login:query')
  const { options, lists } = observe(page, 'api')
  await page.goto(url + '?sessionId=linked')
  await expect(page.locator('#freesia-table-header')).toBeVisible()
  await expect(page.locator('.freesia-search-region')).toHaveCount(0)
  expect(options).toHaveLength(0)
  expect(lists).toHaveLength(0)
})

test('slow status options do not block a linked list or appear as an empty dropdown', async ({
  page
}) => {
  const { options } = observe(page, 'api')
  const gate = Promise.withResolvers<void>()
  await page.route('**/api/log/api/http-statuses', async (route) => {
    await gate.promise
    await route.fulfill({ json: { code: 200, msg: 'OK', data: [503] } })
  })
  try {
    await page.goto('/#/log/api?sessionId=linked')
    await expect(page.locator('.el-table__row').first()).toContainText('api')
    await page.locator('.freesia-search-region .el-select').last().click()
    await expect(page.getByText('加载中', { exact: true })).toBeVisible()
  } finally {
    gate.resolve()
  }
  await expect(page.getByRole('option', { name: '503' })).toBeVisible()
  expect(options).toHaveLength(1)
})
