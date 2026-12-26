import { authorize, expect, test } from './fixtures'

const id = '019ba000-0000-7000-8000-000000000057'
const name = 'Permission fixture'
const role = { roleId: id, roleName: name, roleCode: 'R_CUSTOM', type: 1, enabled: true }
const row = { id, name, active: 1, enabled: 1 }
const result = (record: unknown) => ({ records: [record], total: 1, page: 1, current: 1, size: 20 })

const lists = [
  {
    component: '/system/role',
    prefix: 'system:role',
    create: '新增角色',
    endpoint: '/api/role/list',
    data: result(role)
  },
  {
    component: '/system/menu',
    prefix: 'system:menu',
    create: '添加菜单',
    endpoint: '/api/v3/system/menus',
    data: [{ id, name: 'Example', path: '/example', meta: { title: name } }]
  },
  {
    component: '/system/organization',
    prefix: 'system:organization',
    create: '新增组织',
    endpoint: '/api/organization/tree',
    data: [{ id, name, code: 'ORG', children: [] }]
  },
  {
    component: '/config/mail-group',
    prefix: 'system:mail-group',
    create: '新增分组',
    endpoint: '/api/mail-group/page',
    data: result(row),
    toggle: true
  },
  {
    component: '/config/mail-account',
    prefix: 'system:mail-account',
    create: '新增邮箱',
    endpoint: '/api/mail-account/page',
    data: result({ ...row, username: 'mail@example.test', healthStatus: 'NORMAL' }),
    toggle: true
  },
  {
    component: '/config/file-config',
    prefix: 'system:file-config',
    create: '新增配置',
    endpoint: '/api/file-config/page',
    data: result({ ...row, storage: 1 }),
    toggle: true
  }
]

for (const list of lists) {
  test(
    list.prefix + ' query alone hides writes and the entire action column',
    async ({ api, page }) => {
      const url = authorize(api, list.component, list.prefix + ':query')
      api.set('GET ' + list.endpoint, list.data)
      if (list.prefix === 'system:file-config')
        api.set('GET /api/file-config/supported-storages', [1])
      await page.goto(url)
      const table = page.locator('.el-table')
      await expect(table.getByText(name, { exact: true })).toBeVisible()
      await expect(table.locator('th').getByText('操作', { exact: true })).toHaveCount(0)
      await expect(table.getByRole('button', { name: '更多' })).toHaveCount(0)
      await expect(page.getByRole('button', { name: list.create })).toHaveCount(0)
      await expect(page.getByRole('button', { name: '批量删除' })).toHaveCount(0)
      if (list.toggle) await expect(table.getByRole('switch')).toBeDisabled()
    }
  )
}

for (const grant of ['status', 'update']) {
  test('role ' + grant + ' only enables its own fields', async ({ api, page }) => {
    const url = authorize(api, '/system/role', 'system:role:query', 'system:role:' + grant)
    api.set('GET /api/role/list', result(role))
    await page.goto(url)
    await expect(page.locator('.el-table th').getByText('操作', { exact: true })).toBeVisible()
    await page.getByRole('button', { name: '更多', exact: true }).hover()
    const actions = page.locator('.el-dropdown-menu').getByRole('menuitem')
    await expect(actions).toHaveText(['编辑角色'])
    await actions.click()
    const dialog = page.getByRole('dialog')
    await expect(dialog.locator('input').nth(1)).toHaveValue(name)
    const fields = dialog.getByRole('textbox')
    await expect(fields).toHaveCount(4)
    await expect(fields.first()).toBeDisabled()
    for (const index of [1, 2, 3])
      await expect(fields.nth(index)).toBeEditable({ editable: grant === 'update' })
    await expect(dialog.getByRole('switch')).toBeEnabled({ enabled: grant === 'status' })
  })
}

const details = [
  {
    component: '/system/file-manage',
    prefix: 'system:file',
    endpoint: '/api/file/page',
    data: { id, name, size: 12, state: 'READY', type: 'text/plain', visibility: 'PRIVATE' },
    detail: '文件详情'
  },
  {
    component: '/config/mail-record',
    prefix: 'system:mail-record',
    endpoint: '/api/mail-record/page',
    data: { id, accountName: name, targets: [], result: 'SMTP_ACCEPTED', purpose: 'LOGIN_CODE' },
    detail: '发件详情'
  },
  {
    component: '/system/log/archive',
    prefix: 'system:log:archive',
    endpoint: '/api/log/archives',
    data: {
      id,
      kind: 'login',
      configName: name,
      state: 'DONE',
      processed: 1,
      sizeBytes: 120,
      startAt: '2026-01-10T00:00:00Z',
      endAt: '2026-01-11T00:00:00Z'
    },
    detail: '归档详情'
  },
  ...['login', 'operation', 'api'].map((kind) => ({
    component: '/system/log/' + kind,
    prefix: 'system:log:' + kind,
    endpoint: '/api/log/' + kind + '/list',
    data: { id, username: name, traceId: 'fixture', result: 1 },
    detail: '日志详情'
  }))
]

for (const list of details) {
  test(list.prefix + ' query retains only the detail action', async ({ api, page }) => {
    const url = authorize(api, list.component, list.prefix + ':query')
    api.set('GET ' + list.endpoint, result(list.data))
    if (list.prefix === 'system:file') api.set('GET /api/file/types', [])
    if (list.prefix === 'system:log:api') api.set('GET /api/log/api/http-statuses', [])
    else if (list.endpoint.endsWith('/list'))
      api.set('GET ' + list.endpoint.replace('/list', '/filter-options'), {})
    await page.goto(url)
    await expect(page.locator('.el-table').getByText(name, { exact: true })).toBeVisible()
    await expect(page.getByRole('button', { name: /^(批量删除|上传文件|归档)$/ })).toHaveCount(0)
    await page.getByRole('button', { name: '更多', exact: true }).hover()
    await expect(page.locator('.el-dropdown-menu').getByRole('menuitem')).toHaveText([list.detail])
  })
}

test('archive grants apply to one log kind, not all log pages', async ({ api, page }) => {
  const url = authorize(
    api,
    '/system/log/login',
    'system:log:login:query',
    'system:log:api:archive'
  )
  api.set('GET /api/log/login/list', result({ id, username: name, result: 1 }))
  api.set('GET /api/log/login/filter-options', {})
  await page.goto(url)
  const archive = page.getByRole('button', { name: '归档', exact: true })
  await expect(page.locator('.el-table').getByText(name, { exact: true })).toBeVisible()
  await expect(archive).toHaveCount(0)
  authorize(api, '/system/log/login', 'system:log:login:query', 'system:log:login:archive')
  await page.reload()
  await expect(archive).toBeVisible()
})
