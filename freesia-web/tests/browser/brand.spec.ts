import type { Locator } from '@playwright/test'
import { authorize, expect, test, capture } from './fixtures'

// Record the actual sweep even if a slow runner resumes after it has finished.
async function trackHeadline(target: Locator) {
  await target.evaluate((node) => {
    // Observe from the host: scripts cannot run inside the sandboxed preview.
    const el =
      node instanceof HTMLIFrameElement ? node.contentDocument!.querySelector('h1.title')! : node
    const observer = new MutationObserver(() => {
      if (el.hasAttribute('data-language-reveal') && el.getAnimations().length) {
        el.setAttribute('data-swept', el.textContent?.trim() ?? '')
        observer.disconnect()
      }
    })
    observer.observe(el, { attributeFilter: ['data-language-reveal'] })
  })
}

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
      copyright: 'Orchid Inc.'
    }
  })
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.goto('/#/auth/login')
  await expect(page.locator('.login-left-view .title')).toHaveText('Welcome')
  await expect(page.locator('.text-wrap .subtitle')).toHaveText(
    '于极简之中见丰盈，于留白之处生从容'
  )
  await expect(page.locator('.geometric-decorations')).toBeVisible()
  await expect(page.locator('footer')).toContainText('Orchid Inc.')
  await expect(page).toHaveTitle(/Orchid Console$/)
  await expect(page.locator('html')).toHaveCSS('--el-color-primary', '#197392')
})

test('the built-in sign-in headline is identical in both languages', async ({ page, api }) => {
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  api.set('GET /api/brand', { revision: 0, values: {} })
  await page.goto('/#/auth/login')
  const title = page.locator('.text-wrap h1')
  await expect(title).toHaveText('Freesia Admin')
  await trackHeadline(title)
  await page.locator('.language-btn').click()
  await page.getByText('English', { exact: true }).click()
  await expect(page.locator('.text-wrap .subtitle')).toHaveText(
    'Find richness in simplicity and calm in open space'
  )
  await expect(title).toHaveText('Freesia Admin')
  await expect(page.locator('.text-wrap p')).toHaveCount(1)
  await expect(title).toHaveAttribute('data-swept', 'Freesia Admin')
  await page.setViewportSize({ width: 390, height: 844 })
  const mobile = page.locator('h1:visible')
  await trackHeadline(mobile)
  await page.locator('.language-btn').click()
  await page.getByText('简体中文', { exact: true }).click()
  await expect(mobile).toHaveAttribute('data-swept', 'Freesia Admin')
})

test('sign-in branding stops growing on wide screens while the form stays fixed', async ({
  page,
  api
}) => {
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto('/#/auth/login')
  const copy = page.locator('.login-left-view .text-wrap')
  await expect(copy).toBeVisible()
  for (const [width, height] of [
    [1920, 1080],
    [2560, 1209],
    [5120, 2418]
  ]) {
    await page.setViewportSize({ width, height })
    await expect(copy.locator('h1')).toHaveCSS('font-size', '58px')
    await expect(copy.locator('.subtitle')).toHaveCSS('font-size', '18px')
    await expect(page.locator('.auth-right-wrap')).toHaveCSS('width', '440px')
    expect((await copy.locator('img').boundingBox())!.width).toBeLessThanOrEqual(90)
    const bounds = (await copy.boundingBox())!
    expect(bounds.width).toBeLessThanOrEqual(800)
    expect(Math.abs(bounds.y + bounds.height * 0.6 - height / 2)).toBeLessThan(1)
  }
  await page.setViewportSize({ width: 1180, height: 720 })
  await expect(copy).toBeVisible()
  expect(await copy.evaluate((el) => parseFloat(getComputedStyle(el).fontSize))).toBeLessThan(58)
})

test('localized titles and subtitles follow the locale on desktop and mobile', async ({
  page,
  api
}) => {
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  api.set('GET /api/brand', {
    revision: 1,
    values: {
      headlineZh: '花园管理',
      headlineEn: 'Garden',
      subtitleZh: '花园',
      subtitleEn: 'A garden'
    }
  })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto('/#/auth/login')
  const copy = page.locator('.text-wrap')
  await expect(copy.locator('h1')).toHaveText('花园管理')
  await expect(copy.locator('.subtitle')).toHaveText('花园')
  const lights = page.locator('.geometric-decorations')
  expect(await lights.evaluate((el) => getComputedStyle(el, '::before').animationName)).toBe('none')
  await page.locator('.language-btn').click()
  await page.getByText('English', { exact: true }).click()
  await expect(copy.locator('.subtitle')).toHaveText('A garden')
  await expect(copy.locator('h1')).toHaveText('Garden')
  for (const width of [1180, 1179, 390]) {
    await page.setViewportSize({ width, height: 844 })
    await expect(page.locator('h1:visible')).toHaveText('Garden')
    await expect(page.locator('img:visible').first()).toHaveAttribute('src', /freesia-mark.svg$/)
  }
})

test('hiding the subtitle preserves the title, mark and draft', async ({ page, api }) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET ' + endpoint, {
    revision: 2,
    values: { headlineZh: 'Garden', subtitleZh: '花园' }
  })
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.goto(url)
  const dialog = page.getByRole('dialog')
  const copy = dialog.frameLocator('iframe').locator('.text-wrap')
  for (const subtitle of [0, 1]) {
    await page.locator('[data-field=showSubtitle] .el-switch').click()
    await page.locator('.brand-actions').getByText('预览').click()
    await expect(copy.locator('h1')).toHaveText('Garden')
    await expect(copy.locator('img')).toBeVisible()
    await expect(copy.locator('.subtitle')).toHaveCount(subtitle)
    if (subtitle) await expect(copy.locator('.subtitle')).toHaveText('花园')
    await dialog.locator('.el-dialog__headerbtn').click()
    await expect(dialog).toBeHidden()
  }
  await expect(page.locator('.brand-actions .el-button--primary')).toBeDisabled()
})

test('a single favicon stays fixed while the site switches brand marks', async ({ page, api }) => {
  const mark = '019ba000-0000-7000-8000-000000000002'
  api.set('GET /api/brand', { revision: 1, values: { darkLogo: mark } })
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.route('**/api/brand/images/' + mark, (route) =>
    route.fulfill({
      contentType: 'image/png',
      body: Buffer.from(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=',
        'base64'
      )
    })
  )
  await page.goto('/#/auth/login')
  const icon = page.locator('link[rel=icon]')
  await expect(icon).toHaveAttribute('href', /freesia-mark.svg$/)
  await page.locator('.theme-btn').click()
  await expect(page.locator('.login-left-view img').first()).toHaveAttribute(
    'src',
    '/api/brand/images/' + mark
  )
  await expect(icon).toHaveAttribute('href', /freesia-mark.svg$/)
})

test('query-only settings support previews but do not offer changes', async ({ page, api }) => {
  const url = authorize(api, '/settings/brand-settings', 'settings:brand:query')
  api.set('GET ' + endpoint, initial)
  await page.goto(url)
  await expect(page.locator('.brand-grid input').first()).toHaveAttribute('readonly', '')
  await expect(page.locator('.brand-actions button')).toHaveCount(1)
  await expect(page.locator('input[type=file]')).toHaveCount(0)
  await expect(page.locator('.brand-grid')).toHaveCount(4)
  const marks = page.locator('.brand-art > img')
  await expect(marks.nth(0)).toHaveAttribute('src', /freesia-mark.svg$/)
  await expect(marks.nth(1)).toHaveAttribute('src', /freesia-mark.svg#dark$/)
  await expect(marks.nth(2)).toHaveAttribute('src', /freesia-mark.svg$/)
  await capture('brand-marks', page.locator('.brand-grid').nth(1))
  await expect(marks).toHaveCount(3)
  const login = page.locator('.brand-grid').nth(2)
  await expect(login.locator('.brand-art')).toHaveCount(0)
  await expect(login.locator('.el-switch')).toHaveCount(2)
  await expect(login.locator('.el-switch.is-disabled')).toHaveCount(2)
  await expect(login.locator('[data-field=headline] .el-tag')).toBeVisible()
  await expect(login.locator('[data-field=subtitle] .el-tag')).toBeVisible()
  await capture('brand-login', login)
})

test('the branding preview raises the login copy with or without decorations', async ({
  page,
  api
}) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET ' + endpoint, {
    revision: 3,
    values: {
      illustration: '11111111-2222-3333-4444-555555555555',
      headlineZh: '主标题'.repeat(40),
      subtitleZh: '副标题'.repeat(40)
    }
  })
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.goto(url)
  const decorations = page.locator('[data-field=showDecorations] .el-switch')
  const preview = page.locator('.brand-actions').getByText('预览')
  const dialog = page.getByRole('dialog')
  const frame = dialog.frameLocator('iframe')
  for (const enabled of [false, true]) {
    await decorations.click()
    await preview.click()
    const copy = frame.locator('.text-wrap')
    await expect(copy).toBeVisible()
    await expect(frame.locator('.geometric-decorations')).toHaveCount(enabled ? 1 : 0)
    await expect(frame.locator('.login-left-view img')).toHaveCount(1)
    await expect(copy.locator('h1')).toHaveText('主标题'.repeat(40))
    expect(await copy.evaluate((el) => el.scrollHeight <= el.clientHeight)).toBe(true)
    const offset = await copy.evaluate((el) => {
      const panel = el.parentElement!.getBoundingClientRect()
      const text = el.getBoundingClientRect()
      const expectedTop = Math.max(24, panel.height / 2 - text.height * 0.6)
      return text.top - panel.top - expectedTop
    })
    expect(Math.abs(offset)).toBeLessThan(1)
    await dialog.locator('.el-dialog__headerbtn').click()
    await expect(dialog).toBeHidden()
  }
})

test('all sections and both languages save together without replacing the form', async ({
  page,
  api
}) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET ' + endpoint, { revision: 3, values: { systemZh: '花园' } })
  await page.goto(url)
  const system = page.locator('[data-field=system]')
  const input = system.locator('input')
  const save = page.locator('.brand-actions .el-button--primary')
  await expect(save).toBeDisabled()
  await expect(input).toHaveValue('花园')
  await expect(system.locator('.el-tag')).toHaveCSS('height', '18px')
  await input.fill('花园系统')
  await system.getByRole('button').click()
  const languages = page.locator('.langDropDownStyle:visible')
  await expect(languages.locator('[aria-current=true]')).toHaveText('简体中文')
  await languages.getByText('English').click()
  await expect(input).toHaveValue('')
  await input.fill('Garden')
  await system.getByRole('button').click()
  await expect(languages.locator('[aria-current=true]')).toHaveText('English')
  await languages.getByText('简体中文').click()
  await expect(input).toHaveValue('花园系统')
  await expect(languages).toHaveCount(0)
  await expect(system.locator('input')).toHaveCount(1)
  const owner = page.getByRole('textbox', { name: '版权所有者' })
  await owner.fill('Garden Inc.')
  const headline = page.locator('[data-field=headline] input')
  await expect(headline).toHaveAttribute('placeholder', '花园系统')
  await headline.fill('花园管理')
  const headlineMenu = page.locator('[data-field=headline]').getByRole('button')
  await headlineMenu.click()
  await languages.getByText('English').click()
  await expect(headline).toHaveAttribute('placeholder', 'Garden')
  await expect(headline).toHaveValue('')
  await expect(languages).toHaveCount(0)
  await headline.fill('Garden Admin')
  await headlineMenu.click()
  await languages.getByText('简体中文').click()
  await expect(headline).toHaveValue('花园管理')
  await expect(languages).toHaveCount(0)
  const subtitle = page.locator('[data-field=subtitle]')
  await subtitle.getByRole('button').click()
  await languages.getByText('English').click()
  await expect(subtitle.locator('input')).toHaveAttribute('placeholder', /calm in open space/)
  await expect(languages).toHaveCount(0)
  await subtitle.locator('input').fill('Welcome')
  await expect(input).toHaveValue('花园系统')
  await subtitle.getByRole('button').click()
  await languages.getByText('简体中文').click()
  await subtitle.locator('input').fill('欢迎')
  await page.locator('[data-field=showSubtitle] .el-switch').click()
  const fields = {
    systemEn: 'Garden',
    systemZh: '花园系统',
    copyright: 'Garden Inc.',
    headlineZh: '花园管理',
    headlineEn: 'Garden Admin',
    subtitleZh: '欢迎',
    subtitleEn: 'Welcome',
    showSubtitle: 'false'
  }
  const handle = await input.elementHandle()
  let complete!: () => void
  const release = new Promise<void>((resolve) => {
    complete = resolve
  })
  await page.route('**' + endpoint, async (route) => {
    await release
    await route.fulfill({ json: { code: 200, msg: 'OK', data: { revision: 4, values: fields } } })
  })
  const request = page.waitForRequest('**' + endpoint)
  await save.click()
  expect((await request).postDataJSON()).toEqual({ revision: 3, fields, images: {} })
  await expect(save).toBeDisabled()
  await expect(input).toHaveValue('花园系统')
  await expect(input).not.toHaveAttribute('disabled')
  complete()
  await expect(page.locator('.el-message--success')).toContainText('保存成功')
  await expect(save).toBeDisabled()
  expect(await handle?.evaluate((el) => el.isConnected)).toBe(true)
  await expect(headline).toHaveValue('花园管理')
  await expect(subtitle.locator('input')).toHaveValue('欢迎')
  await page.getByRole('button', { name: '恢复默认' }).click()
  await page.locator('.el-message-box .el-button--primary').click()
  await expect(input).toHaveValue('')
  await expect(headline).toHaveValue('')
  await expect(page.locator('[data-field=showSubtitle] .el-switch')).toHaveClass(/is-checked/)
  await expect(owner).toHaveValue('')
  await expect(save).toBeEnabled()
})

test('the isolated preview renders the actual login, themed decorations and responsive breakpoints', async ({
  page,
  api
}) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET /api/auth/access-config', { loginMethods: ['password', 'email_code'] })
  api.set('GET ' + endpoint, { revision: 3, values: { ...initial.values, darkColor: '#FFB860' } })
  await page.goto(url)
  await page.locator('[data-field=system] input').fill('Garden')
  await page.locator('[data-field=headline] input').fill('Welcome')
  await page.locator('.brand-actions').getByText('预览').click()
  const dialog = page.getByRole('dialog')
  const frame = dialog.frameLocator('iframe')
  await expect(frame.locator('.text-wrap h1')).toHaveText('Welcome')
  await expect(frame.locator('.drag_verify')).toBeVisible()
  await expect(frame.locator('.auth-right-wrap input').first()).toHaveValue('')
  await expect(frame.locator('.geometric-decorations')).toHaveCSS('color', 'rgb(25, 115, 146)')
  await expect(page).toHaveTitle(/Orchid Console$/)
  await capture('brand-desktop', dialog)
  await expect(dialog.locator('.el-switch')).toHaveCount(0)
  const screen = dialog.locator('iframe')
  const ratio = () =>
    screen.evaluate((node) => {
      const rect = node.getBoundingClientRect()
      return rect.width / rect.height
    })
  await expect.poll(ratio).toBeCloseTo(16 / 9, 2)
  await expect(frame.locator('.auth-right-wrap')).toHaveAttribute('inert', '')
  await frame.locator('.theme-btn').click()
  await expect(frame.locator('html')).toHaveClass('dark')
  await expect(frame.locator('.geometric-decorations')).toHaveCSS('color', 'rgb(255, 184, 96)')
  await expect(page.locator('html')).not.toHaveClass('dark')
  await dialog.locator('.viewport-switch button').nth(2).click()
  await expect(frame.locator('.login-left-view')).toBeHidden()
  await expect(frame.locator('body')).toHaveCSS('width', '390px')
  await expect(frame.locator('html')).toHaveClass('dark')
  await frame.getByRole('button', { name: '日间' }).click()
  await expect(frame.locator('html')).not.toHaveClass('dark')
  await dialog.locator('.viewport-switch button').nth(1).click()
  await expect(frame.locator('body')).toHaveCSS('width', '648px')
  await page.setViewportSize({ width: 1536, height: 864 })
  await dialog.locator('.viewport-switch button').first().click()
  await expect(frame.locator('body')).toHaveCSS('width', '1280px')
  await expect.poll(ratio).toBeCloseTo(16 / 9, 2)
  await frame.locator('.theme-btn').click()
  await expect(frame.locator('html')).toHaveClass('dark')
  await expect(page.locator('html')).not.toHaveClass('dark')
  await dialog.locator('.el-dialog__headerbtn').click()
  await expect(dialog).toBeHidden()
  await page.locator('.brand-actions').getByText('预览').click()
  await expect(frame.locator('.drag_verify')).toBeVisible()
  await expect(frame.locator('html')).not.toHaveClass('dark')
})

test('preview palette and language follow the device without changing user preferences or drafts', async ({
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
  api.set('GET /api/auth/access-config', { loginMethods: ['password', 'email_code'] })
  await page.goto(url)
  const open = page.locator('.brand-actions').getByText('预览')
  await open.click()
  const dialog = page.getByRole('dialog')
  const frame = dialog.frameLocator('iframe')
  const html = frame.locator('html')
  const palette = frame.locator('.palette-btn')
  // Wait for the host dialog's scale animation, not just the inner frame.
  await expect(palette).toBeVisible()
  await expect
    .poll(() => dialog.locator('.el-dialog').evaluate((node) => node.getAnimations().length))
    .toBe(0)
  await palette.hover()
  await frame.locator('.color-dot[aria-label="#5D87FF"]').click()
  await expect(html).toHaveCSS('--el-color-primary', '#5D87FF')
  const headline = frame.locator('.login-left-view .title')
  await trackHeadline(dialog.locator('iframe'))
  await frame.locator('.language-btn').click()
  await frame.getByText('English', { exact: true }).click()
  await expect(headline).toHaveText('Orchid Admin')
  await expect(headline).toHaveAttribute('data-swept', 'Orchid Admin')
  await expect(page.locator('[data-language-reveal]')).toHaveCount(0)
  await expect(frame.locator('.text-wrap .subtitle')).toHaveText(
    'Find richness in simplicity and calm in open space'
  )
  await expect(frame.locator('.auth-right-wrap .title')).toHaveText('Welcome back')
  await expect(page.locator('html')).toHaveCSS('--el-color-primary', '#197392')
  await expect(page.locator('[data-field=system] input')).toHaveValue('Orchid')
  await expect(frame.locator('.dv_text')).toContainText('Please slide to verify')
  await expect(frame.getByPlaceholder('Username or security email', { exact: true })).toBeVisible()
  await frame.getByRole('button', { name: 'Dark' }).click()
  await expect(html).toHaveCSS('--el-color-primary', '#9CB7FF')
  await dialog.locator('.viewport-switch button').nth(2).click()
  await expect(frame.locator('body')).toHaveCSS('width', '390px')
  await expect(frame.locator('h1:visible')).toHaveText('Orchid Admin')
  await palette.click()
  await frame.locator('.color-dot[aria-label="Identity"]').click()
  await frame.getByRole('button', { name: 'Light' }).click()
  await expect(html).toHaveCSS('--el-color-primary', '#197392')
  await frame.locator('.language-btn').click()
  await frame.getByText('简体中文', { exact: true }).click()
  await expect(frame.locator('h1:visible')).toHaveText('Orchid')
  await expect(page.locator('html')).toHaveCSS('--el-color-primary', '#197392')
  await dialog.locator('.el-dialog__headerbtn').click()
  await expect(open).toBeVisible()
  await expect(page.locator('.brand-actions .el-button--primary')).toBeDisabled()
})

test('device motion never reflows visible login text through intermediate layouts', async ({
  page,
  api
}) => {
  await page.setViewportSize({ width: 2560, height: 1440 })
  const url = authorize(api, '/settings/brand-settings', 'settings:brand:query')
  api.set('GET ' + endpoint, initial)
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.goto(url)
  await page.locator('.brand-actions button').click()
  const dialog = page.getByRole('dialog')
  const frame = dialog.frameLocator('iframe')
  await expect(frame.locator('.auth-right-wrap .title')).toBeVisible()
  await capture('brand-desktop-2k', dialog)
  const screen = dialog.locator('iframe')
  const bounds = await screen.boundingBox()
  expect(bounds!.width).toBeGreaterThanOrEqual(1280)
  expect(bounds!.width).toBeLessThanOrEqual(1440)
  const layouts = await screen.evaluate(async (el: HTMLIFrameElement) => {
    const controls = document.querySelectorAll<HTMLButtonElement>('.viewport-switch button')
    const samples = new Set<string>()
    for (const index of [2, 1, 0]) {
      controls[index].click()
      const start = performance.now()
      do {
        await new Promise(requestAnimationFrame)
        const doc = el.contentDocument!
        const title = doc.querySelector('.auth-right-wrap .title')!.getBoundingClientRect()
        const input = doc.querySelector('input')!.getBoundingClientRect()
        if (Number(getComputedStyle(el).opacity) > 0)
          samples.add([el.clientWidth, title.x, title.y, input.x, input.y].join(':'))
      } while (performance.now() - start < 400)
    }
    return [...samples].map((sample) => Number(sample.split(':')[0]))
  })
  expect(layouts.sort((a, b) => a - b)).toEqual([390, 648, 1280])
  await dialog.locator('.viewport-switch button').nth(1).click()
  await expect(frame.locator('body')).toHaveCSS('width', '648px')
  await expect
    .poll(() =>
      dialog.locator('.el-dialog').evaluate((node) => node.getAnimations({ subtree: true }).length)
    )
    .toBe(0)
  await capture('brand-tablet-2k', dialog)
  const tablet = (await screen.boundingBox())!
  expect(tablet.width / tablet.height).toBeCloseTo(3 / 4, 2)
  expect(tablet.height).toBeGreaterThanOrEqual(864)
  expect((await dialog.locator('.el-dialog').boundingBox())!.width).toBeCloseTo(
    tablet.width + 32,
    0
  )
  const form = (await frame.locator('.auth-right-wrap').boundingBox())!
  expect(form.width).toBeGreaterThanOrEqual(440)
})

test('a new preview fits the host and starts on its matching device', async ({ page, api }) => {
  const url = authorize(api, '/settings/brand-settings', 'settings:brand:query')
  api.set('GET ' + endpoint, initial)
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.emulateMedia({ reducedMotion: 'reduce' })
  await page.goto(url)
  for (const [width, height, device] of [
    [320, 568, 2],
    [390, 844, 2],
    [768, 1024, 1],
    [1280, 720, 0],
    [820, 400, 0]
  ]) {
    await page.setViewportSize({ width, height })
    await page.locator('.brand-actions button').click()
    const dialog = page.getByRole('dialog')
    const controls = dialog.locator('.viewport-switch button')
    const frame = dialog.frameLocator('iframe')
    await expect(frame.locator('.auth-right-wrap .title')).toBeVisible()
    await expect(controls.nth(device)).toHaveAttribute('aria-pressed', 'true')
    for (const [i, w] of [1280, 648, 390].entries()) {
      await controls.nth(i).click()
      await expect(frame.locator('body')).toHaveCSS('width', w + 'px')
      await expect(dialog.locator('.el-dialog')).toBeInViewport({ ratio: 1 })
      const box = (await dialog.locator('iframe').boundingBox())!
      expect(Math.abs(box.x + box.width / 2 - width / 2)).toBeLessThan(1)
      expect(await frame.locator('body').evaluate((el) => el.scrollWidth)).toBeLessThanOrEqual(w)
    }
    await dialog.locator('.el-dialog__headerbtn').click()
    await expect(dialog).toBeHidden()
  }
})

test('language controls respect the preference and the retired layout falls back to vertical', async ({
  page,
  api
}) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET /api/account/info', {
    ...(api.get('GET /api/account/info') as object),
    language: 'en'
  })
  api.set('GET ' + endpoint, initial)
  await page.goto(url)
  await expect(page.locator('[data-field=system] input')).toHaveValue('Orchid Admin')
  await page.evaluate(() => {
    const key = Object.keys(localStorage).find((key) => key.endsWith('-setting'))!
    const settings = JSON.parse(localStorage.getItem(key)!)
    localStorage.setItem(
      key,
      JSON.stringify({ ...settings, showLanguage: false, menuType: 'dual-menu' })
    )
  })
  await page.reload()
  await expect(page.locator('[data-field=system] input')).toHaveValue('Orchid Admin')
  await expect(page.locator('.brand-grid .el-dropdown')).toHaveCount(0)
  await expect(page.locator('.menu-left')).toBeVisible()
  api.set('GET /api/auth/access-config', { loginMethods: ['password'] })
  await page.locator('.brand-actions button').first().click()
  const frame = page.frameLocator('iframe')
  await expect(frame.locator('.auth-right-wrap .title')).toHaveText('Welcome back')
  await expect(frame.locator('.language-btn')).toHaveCount(0)
})

test('image selection only changes the draft after preview confirmation', async ({ page, api }) => {
  const url = authorize(
    api,
    '/settings/brand-settings',
    'settings:brand:query',
    'settings:brand:update'
  )
  api.set('GET ' + endpoint, initial)
  await page.goto(url)
  const grid = page.locator('.brand-grid').nth(1)
  const trigger = grid.getByRole('button', { name: '日间标识' })
  await expect(page.getByText('选择图片', { exact: true })).toHaveCount(0)
  const editors = page.locator('.brand-art button')
  await expect(editors).toHaveCount(3)
  for (const editor of await editors.all()) {
    expect(await editor.textContent()).toBe('')
    await expect(editor).toHaveAttribute('aria-haspopup', 'dialog')
  }
  for (const art of await grid.locator('.brand-art').all()) {
    await expect(art).toHaveCSS('width', '96px')
    await expect(art).toHaveCSS('height', '96px')
  }
  const sample = (fill: string) => ({
    name: 'test.svg',
    mimeType: 'image/svg+xml',
    buffer: Buffer.from(
      `<svg xmlns="http://www.w3.org/2000/svg" width="200" height="100"><rect fill="${fill}" width="200" height="100"/><rect fill="white" x="90" width="20" height="100"/></svg>`
    )
  })
  const save = page.locator('.brand-actions .el-button--primary')
  const dialog = page.getByRole('dialog', { name: '日间标识' })
  const preview = dialog.locator('.image-preview img')
  const stage = dialog.locator('.image-stage')
  async function checkSquares() {
    const size = await stage.evaluate((el) => getComputedStyle(el).width)
    await expect(stage).toHaveCSS('height', size)
    await expect(dialog.locator('.image-preview')).toHaveCSS('width', size)
    await expect(dialog.locator('.image-preview')).toHaveCSS('height', size)
    await expect(dialog.locator('.el-dialog')).toHaveCSS('max-width', '312px')
  }
  async function choose(fill: string) {
    const chooser = page.waitForEvent('filechooser')
    await stage.locator('button.choose-image').click()
    await (await chooser).setFiles(sample(fill))
    await expect(stage.locator('canvas.canvas')).toBeVisible()
    await expect(dialog.getByRole('button', { name: '确认' })).toBeEnabled()
    await checkSquares()
    await expect(stage).toHaveAttribute('aria-busy', 'false')
  }
  await trigger.click()
  await expect(preview).toHaveAttribute('src', /freesia-mark.svg$/)
  await expect(dialog.getByText('选择图片', { exact: true })).toHaveCount(0)
  await expect(dialog.getByRole('button', { name: '确认' })).toBeDisabled()
  await checkSquares()
  await capture('brand-image-before-upload', dialog)
  await choose('purple')
  await expect(preview).toHaveAttribute('src', /^data:image\/png;base64,/)
  await expect(grid.locator('.brand-art img').first()).toHaveAttribute('src', /freesia-mark.svg$/)
  await page.keyboard.press('Escape')
  await dialog.getByRole('button', { name: '取消' }).click()
  await expect(dialog).toBeHidden()
  await expect(save).toBeDisabled()
  await trigger.click()
  await choose('purple')
  const first = await preview.getAttribute('src')
  await choose('teal')
  await expect(preview).not.toHaveAttribute('src', first!)
  const center = (await preview.getAttribute('src'))!
  const canvas = stage.locator('.canvasSelectBox')
  const rect = (await canvas.boundingBox())!
  await page.mouse.move(rect.x + 64, rect.y + 64)
  await page.mouse.down()
  await page.mouse.move(rect.x + 24, rect.y + 64, { steps: 5 })
  await page.mouse.up()
  await expect(preview).not.toHaveAttribute('src', center)
  const selected = await preview.getAttribute('src')
  expect(
    await preview.evaluate((img: HTMLImageElement) => img.naturalWidth / img.naturalHeight)
  ).toBe(1)
  await dialog.locator('.el-dialog__header').hover()
  await capture('brand-image-picker', dialog)
  await dialog.getByRole('button', { name: '确认' }).click()
  await expect(dialog).toBeHidden()
  await expect(save).toBeEnabled()
  const images = grid.locator('.brand-art img')
  await expect(images).toHaveCount(3)
  for (const image of await images.all()) await expect(image).toHaveAttribute('src', selected!)
  await page.setViewportSize({ width: 390, height: 844 })
  await trigger.click()
  await expect(preview).toHaveAttribute('src', selected!)
  await expect(dialog.getByRole('button', { name: '确认' })).toBeInViewport({ ratio: 1 })
  await checkSquares()
  await capture('brand-image-mobile', dialog)
  await choose('red')
  await dialog.locator('.el-dialog__headerbtn').click()
  await expect(dialog).toBeHidden()
  await expect(images.first()).toHaveAttribute('src', selected!)
  await grid.getByRole('button', { name: '移除' }).click()
  await expect(grid.locator('.brand-art img').first()).toHaveAttribute('src', /freesia-mark.svg$/)
  await expect(save).toBeDisabled()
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
  const name = page.locator('[data-field=system] input')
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
  await expect(save).toBeDisabled()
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
