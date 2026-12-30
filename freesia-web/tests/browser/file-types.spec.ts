import type { Page } from '@playwright/test'
import { authorize, expect, signIn, test } from './fixtures'

const url = '/#/storage/file-manage'
const list = 'GET /api/file/page'
const types = 'GET /api/file/types'

function file(id: number, name: string, type: string) {
  return {
    id: '019ba000-0000-7000-8000-00000000000' + id,
    name,
    type,
    size: 5,
    storage: 1,
    state: 'READY',
    visibility: 'private'
  }
}

const text = file(1, 'sample.txt', 'text/plain')
const image = file(2, 'sample.png', 'image/png')
const pdf = file(3, 'sample.pdf', 'application/pdf')

function files(...records: unknown[]) {
  return { records, total: records.length, page: 1, size: 20, pages: 1 }
}

function observe(page: Page) {
  const lists: URLSearchParams[] = []
  const options: string[] = []
  page.on('request', (request) => {
    const { pathname, searchParams } = new URL(request.url())
    if (pathname === '/api/file/page') lists.push(searchParams)
    if (pathname === '/api/file/types') options.push(pathname)
  })
  const buttons = page.locator('#freesia-table-header .button')
  const bar = page.locator('.freesia-search-region')
  return {
    lists,
    options,
    bar,
    select: bar.locator('.el-select').first(),
    toggle: buttons.first(),
    refresh: buttons.nth(1)
  }
}

async function upload(page: Page) {
  await page.getByRole('button', { name: '上传文件' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.locator('input[type=file]').setInputFiles({
    name: text.name,
    mimeType: text.type,
    buffer: Buffer.from('hello')
  })
  await dialog.getByRole('button', { name: '上传', exact: true }).click()
  await expect(dialog).toBeHidden()
}

test.beforeEach(({ api }) => {
  signIn(
    api,
    ['system:file:query', 'system:file:upload', 'system:file:delete', 'system:file-config:query'],
    [
      {
        path: '/storage',
        name: 'StorageManagement',
        component: '/index/index',
        meta: { title: '存储管理' },
        children: [
          {
            path: 'file-manage',
            name: 'FileManage',
            component: '/system/file-manage',
            meta: { title: '文件管理', keepAlive: true }
          },
          {
            path: 'file-config',
            name: 'FileConfig',
            component: '/config/file-config',
            meta: { title: '存储配置', keepAlive: true }
          }
        ]
      }
    ]
  )
  api.set('GET /api/file-config/supported-storages', [1])
  api.set('GET /api/file-config/page', files({ id: image.id, name: 'Storage fixture', storage: 1 }))
  api.set(list, files(image))
  api.set(types, [image.type])
  api.set('GET /api/file/direct/available', false)
  api.set('POST /api/file/upload', text)
})

test('collapsed search skips types on entry, refresh, return, upload and deletes', async ({
  api,
  page
}) => {
  const { lists, options, bar, refresh, toggle, select } = observe(page)
  const rows = page.locator('.el-table__row')
  await page.goto(url)
  await expect(rows.first()).toContainText(image.name)
  await expect(bar).toBeHidden()
  api.set(list, files(pdf))
  await refresh.click()
  await expect(rows.first()).toContainText(pdf.name)
  await page.goto('/#/storage/file-config')
  await expect(rows.first()).toContainText('Storage fixture')
  api.set(list, files(image, pdf))
  await page.goBack()
  await expect(rows.first()).toContainText(image.name)
  await expect(bar).toBeHidden()

  api.set(list, files(text, image, pdf))
  await upload(page)
  await expect(rows.first()).toContainText(text.name)
  api.set('DELETE /api/file/delete', true)
  api.set(list, files(image, pdf))
  await rows.first().getByRole('button', { name: '更多' }).hover()
  await page.getByRole('menuitem', { name: '删除文件' }).click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(rows.first()).toContainText(image.name)

  api.set('DELETE /api/file/delete-batch', [
    { id: image.id, deleted: true, code: 200 },
    { id: pdf.id, deleted: false, code: 13009 }
  ])
  api.set(list, files(pdf))
  api.set(types, [pdf.type])
  await page.locator('.el-table__header .el-checkbox').click()
  await page.getByRole('button', { name: '批量删除' }).click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(rows).toHaveCount(1)
  await expect(rows.first()).toContainText(pdf.name)
  await expect(page.getByText('以下文件未删除：' + pdf.name)).toBeVisible()
  expect(lists).toHaveLength(6)
  for (const params of lists) expect(Object.fromEntries(params)).toEqual({ page: '1', size: '20' })
  expect(options).toHaveLength(0)
  await toggle.click()
  await select.click()
  await expect(page.getByRole('option')).toHaveText([pdf.type])
  expect(options).toHaveLength(1)
})

test('a late read cannot undo the visible type refresh after an upload', async ({ api, page }) => {
  const { options, select, toggle } = observe(page)
  const gate = Promise.withResolvers<void>()
  await page.route(
    '**/api/file/types',
    async (route) => {
      await gate.promise
      await route.fulfill({ json: { code: 200, msg: 'OK', data: [image.type] } })
    },
    { times: 1 }
  )
  await page.goto(url)
  const choices = page.getByRole('option')
  await toggle.click()
  await select.click()
  await expect(page.getByText('加载中', { exact: true })).toBeVisible()
  try {
    await page.keyboard.press('Escape')
    expect(options).toHaveLength(1)
    api.set(list, files(text, image))
    api.set(types, [image.type, text.type])
    await upload(page)
    await expect(page.locator('.el-table__row').first()).toContainText(text.name)
    await select.click()
    await expect(choices).toHaveText([image.type, text.type])
    await page.keyboard.press('Escape')
  } finally {
    const late = page.waitForResponse('**/api/file/types')
    gate.resolve()
    await (await late).finished()
  }
  await select.click()
  await expect(choices).toHaveText([image.type, text.type])
  expect(options).toHaveLength(2)
})

test('hidden writes and cached returns renew choices without applying a draft', async ({
  api,
  page
}) => {
  const { options, lists, select, toggle, bar } = observe(page)
  await page.goto(url)
  await toggle.click()
  await select.click()
  await page.getByRole('option', { name: image.type }).click()
  await bar.locator('.search-button').click()
  await expect.poll(() => lists.length).toBe(2)
  expect(lists[1].get('__operationLogQuery')).toBe('true')
  const draft = bar.getByRole('textbox').first()
  await draft.fill('draft')
  await toggle.click()
  await expect(bar).toBeHidden()
  await toggle.click()
  await expect(draft).toHaveValue('draft')
  await expect(select).toContainText(image.type)
  expect(options).toHaveLength(1)

  await toggle.click()
  await expect(bar).toBeHidden()
  api.set(types, [image.type, text.type])
  await upload(page)
  await expect.poll(() => lists.length).toBe(3)
  expect(options).toHaveLength(1)
  await toggle.click()
  await select.click()
  await expect(page.getByRole('option')).toHaveText([image.type, text.type])
  expect(options).toHaveLength(2)
  await page.keyboard.press('Escape')
  await page.goto('/#/storage/file-config')
  await expect(page.locator('.el-table__row').first()).toContainText('Storage fixture')
  api.set(types, [pdf.type, image.type])
  await page.goBack()
  await expect(draft).toHaveValue('draft')
  await expect(select).toContainText(image.type)
  await select.click()
  await expect(page.getByRole('option')).toHaveText([pdf.type, image.type])
  expect(options).toHaveLength(3)
  expect(lists).toHaveLength(4)
  for (const params of lists.slice(2))
    expect(Object.fromEntries(params)).toEqual({ page: '1', size: '20', type: image.type })
})

test('upload permission alone cannot trigger list or type reads', async ({ page, api }) => {
  const { options, lists, bar } = observe(page)
  await page.goto(authorize(api, '/system/file-manage', 'system:file:upload'))
  await upload(page)
  await expect(page.getByText('上传成功。')).toBeVisible()
  await expect(bar).toHaveCount(0)
  expect(options).toHaveLength(0)
  expect(lists).toHaveLength(0)
})
