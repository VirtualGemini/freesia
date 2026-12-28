import { capture, expect, signIn, test } from './fixtures'

test.beforeEach(({ api }) => {
  const account = {
    accountId: '019ba000-0000-7000-8000-000000000047',
    username: 'jane',
    nickname: 'Jane',
    roleCodes: [],
    roles: [],
    organizationId: null,
    status: '1',
    activeStatus: 2
  }
  api.set('GET /api/account/list', { records: [account], total: 1, page: 1, size: 20 })
  api.set('GET /api/account/' + account.accountId + '/detail-card', {
    account,
    header: account,
    profile: { nickname: 'Jane', introduction: 'First line\nSecond line', tags: [] },
    security: {
      emailMfaEnabled: true,
      securityEmail: 'j*****e@example.test',
      totpMfaEnabled: false
    }
  })
  api.set('GET /api/account/avatar/available', true)
  api.set('GET /api/organization/options', [])
})

test('query access only exposes details and the drawer fits both breakpoints', async ({
  page,
  api
}) => {
  signIn(api, ['system:account:query'])
  await page.goto('/#/system/account')
  await page.getByRole('button', { name: '更多', exact: true }).hover()
  const detail = page.getByRole('menu').getByText('账号详情', { exact: true })
  await expect(detail).toBeVisible()
  await expect(page.getByRole('menu').getByText('编辑账号', { exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '新增账号' })).toHaveCount(0)
  await detail.click()
  const drawer = page.locator('.account-detail-drawer')
  await expect(drawer.locator('.detail-tabs')).toBeVisible()
  for (const [width, expected] of [
    [961, 760],
    [960, 826],
    [641, 551],
    [640, 640],
    [375, 375],
    [1280, 760]
  ]) {
    await page.setViewportSize({ width, height: 820 })
    await expect(drawer).toHaveJSProperty('offsetWidth', expected)
    await expect(drawer).toBeInViewport({ ratio: 0.99 })
    const values = drawer.locator('.hero-meta-list, .detail-list:visible').locator('.detail-value')
    await expect(values.first()).toHaveText('')
    const collapsed = await values.evaluateAll((fields) =>
      fields
        .filter((el) => el.clientHeight < parseFloat(getComputedStyle(el).lineHeight))
        .map((el) => el.previousElementSibling?.textContent)
    )
    expect(collapsed).toEqual([])
    await expect(values.filter({ hasText: 'First line' })).toHaveJSProperty('clientHeight', 48)
    if (width === 375) await capture('phone-details', drawer)
  }
  await page.mouse.click(4, 4)
  await expect(drawer).toBeHidden()
})

test('edit keeps the draft on Escape and backdrop clicks, then discards it on close', async ({
  page,
  api
}) => {
  signIn(api, ['system:account:query', 'system:account:update'])
  await page.goto('/#/system/account')
  const drawer = page.locator('.account-edit-drawer')
  const name = drawer.locator('input:visible').first()
  async function edit() {
    await page.mouse.move(400, 400)
    await page.getByRole('button', { name: '更多', exact: true }).hover()
    await page.getByRole('menu').getByText('编辑账号', { exact: true }).click()
    await expect(name).toHaveValue('Jane')
  }
  await edit()
  await name.fill('Draft')
  await page.keyboard.press('Escape')
  await page.mouse.click(4, 4)
  await expect(name).toHaveValue('Draft')
  await drawer.locator('.el-drawer__close-btn').click()
  await expect(drawer).toBeHidden()
  await edit()
})

test('closing a focused create form never clears, collapses or flashes validation mid-animation', async ({
  page,
  api
}) => {
  signIn(api, ['system:account:query', 'system:account:create'])
  await page.goto('/#/system/account')
  const create = page.getByRole('button', { name: '新增账号' })
  await create.click()
  const dialog = page.locator('.el-dialog:visible')
  const username = dialog.locator('input').first()
  await username.fill('draft-user')
  await dialog.locator('input[type=password]').focus()
  const sample = await dialog.evaluateHandle((element) => {
    const input = element.querySelector('input')!
    const height = element.clientHeight
    const frames: string[] = []
    function frame() {
      if (!element.clientHeight) return
      const error = element.querySelector('.el-form-item__error')
      if (error && getComputedStyle(error).visibility !== 'hidden') frames.push('validation')
      else if (!input.isConnected || input.value !== 'draft-user') frames.push('cleared')
      else if (element.clientHeight !== height) frames.push('resized')
      else frames.push('intact')
      requestAnimationFrame(frame)
    }
    element.addEventListener('pointerdown', () => requestAnimationFrame(frame), { once: true })
    return frames
  })
  await dialog.locator('.el-dialog__headerbtn').click()
  await expect(dialog).toBeHidden()
  const frames = await sample.jsonValue()
  expect(frames.length).toBeGreaterThan(1)
  expect([...new Set(frames)]).toEqual(['intact'])
  await create.click()
  await expect(username).toHaveValue('')
})

test('top progress defaults on, remembers opt-out and resets to on', async ({ page, api }) => {
  // The width options use two remote Iconify collections. Keep this test offline.
  await page.route('**/{icon-park-outline,ix}.json?*', (route) => route.fulfill({ status: 404 }))
  signIn(api, ['system:account:query'])
  await page.goto('/#/system/account')
  const open = page.locator('.setting-btn')
  const row = page.locator('.setting-modal .flex-cb').filter({ hasText: '显示顶部进度条' })
  const progress = row.getByRole('switch')
  await open.click()
  await expect(progress).toBeChecked()
  await row.locator('.el-switch').click()
  await expect(progress).not.toBeChecked()
  await page.reload()
  await open.click()
  await expect(row).toBeVisible()
  await expect(progress).not.toBeChecked()
  await Promise.all([
    page.waitForEvent('load'),
    page.getByRole('button', { name: '重置配置' }).click()
  ])
  await open.click()
  await expect(progress).toBeChecked()
})

test('a profile draft survives a language switch without stale validation', async ({
  page,
  api
}) => {
  signIn(api, [])
  api.set('GET /api/account/detail', api.get('GET /api/account/info'))
  api.set('PUT /api/account/language', true)
  await page.goto('/#/system/account-center')
  const form = page.locator('.profile-form')
  const email = form.getByLabel('邮箱', { exact: true })
  await email.fill('draft')
  await email.blur()
  await expect(form.locator('.el-form-item.is-error')).toHaveCount(1)
  await page.locator('.language-btn').click()
  await page.getByText('English', { exact: true }).click()
  await expect(form.locator('.el-form-item.is-error')).toHaveCount(0)
  const draft = form.getByLabel('Email', { exact: true })
  await expect(draft).toHaveValue('draft')
  await draft.focus()
  await draft.blur()
  await expect(form.locator('.el-form-item__error')).toHaveText('Enter a valid contact email.')
})
