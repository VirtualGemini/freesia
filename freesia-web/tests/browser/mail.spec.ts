import { capture, expect, signIn, test } from './fixtures'

test('query alone permits preview but not editing, copying or deleting templates', async ({
  api,
  page
}) => {
  await openTemplates(page, api, true)
  await expect(page.getByRole('button', { name: /^(新增模板|批量删除)$/ })).toHaveCount(0)
  await page.getByRole('button', { name: '更多', exact: true }).hover()
  await expect(page.locator('.el-dropdown-menu').getByRole('menuitem')).toHaveText(['预览模版'])
})

test('an empty preview subject still occupies one line', async ({ page, api }) => {
  await openTemplates(page, api, true)
  api.set('POST /api/mail-template/preview', { subject: '', html: '<p>正文</p>' })
  await page.getByRole('button', { name: '更多', exact: true }).hover()
  await page.getByRole('menuitem', { name: '预览模版' }).click()
  const subject = page.locator('.mail-preview__subject')
  await expect(subject).toHaveText('')
  await expect(subject).toBeVisible()
})

async function openTemplates(
  page: import('@playwright/test').Page,
  api: Map<string, unknown>,
  readOnly = false
) {
  signIn(api, [
    'system:mail-template:query',
    ...(readOnly ? [] : ['system:mail-template:create', 'system:mail-template:editor'])
  ])
  mockTemplates(api)
  await page.setViewportSize({ width: 1440, height: 850 })
  await page.goto('/#/mail/mail-template')
  await expect(page.getByText('预览测试', { exact: true })).toBeVisible()
}

function mockTemplates(api: Map<string, unknown>) {
  const template = {
    id: '019ba000-0000-7000-8000-000000000002',
    name: '预览测试',
    subject: '安全提醒',
    templateType: 'CUSTOM',
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'zh',
    enabled: 1
  }
  api.set('GET /api/mail-template/page', {
    records: [template],
    total: 1,
    page: 1,
    size: 20,
    pages: 1
  })
  api.set('GET /api/mail-template/metadata', {
    languages: ['zh', 'en'],
    templateTypes: ['SYSTEM', 'CUSTOM'],
    variables: [],
    sendTypes: [template.sendType],
    previewSample: { appName: 'Freesia', username: 'Tester' }
  })
  api.set('GET /api/mail-template/builtin', {
    ...template,
    templateType: 'SYSTEM',
    content: '<p>正文</p>'
  })
  api.set('GET /api/mail-template/get', { ...template, content: '<p>安全提醒</p><p>正文</p>' })
  api.set('POST /api/mail-template/preview', { subject: template.subject, html: '<p>预览正文</p>' })
}

test('template form preserves text, button gaps and gutters across the column breakpoint', async ({
  page,
  api
}) => {
  await openTemplates(page, api)
  await page.getByRole('button', { name: '新增模板' }).click()
  const dialog = page.locator('.mail-template-dialog')
  const input = dialog.locator('input').first()
  await input.fill('Draft')
  for (const width of [1440, 768, 641, 640, 375, 1440]) {
    await page.setViewportSize({ width, height: 850 })
    await expect
      .poll(() =>
        dialog.evaluate((el) => {
          const rect = el.getBoundingClientRect()
          const column = el.querySelector('.el-col')!
          const [cancel, submit] = Array.from(
            el.querySelectorAll('.el-dialog__footer button'),
            (b) => b.getBoundingClientRect()
          )
          return {
            width: Math.round(rect.width),
            gutter: Math.round(rect.x),
            span: Math.round((column.clientWidth / column.parentElement!.clientWidth) * 24),
            gap: Math.round(submit.left - cancel.right)
          }
        })
      )
      .toEqual({
        width: Math.min(880, width - 24),
        gutter: Math.max(12, (width - 880) / 2),
        span: width <= 640 ? 24 : 12,
        gap: 8
      })
    await expect(input).toHaveValue('Draft')
    if (width === 641) await capture('tablet-form', dialog)
  }
  await page.keyboard.press('Escape')
  await page.mouse.click(4, 4)
  await dialog.getByRole('button', { name: '取消' }).click()
  await expect(dialog).toBeHidden()
})

const sizes = [
  ['平板', 520],
  ['手机', 380],
  ['桌面', 640]
] as const

test('list preview resizes one centered document without clipping or reloading', async ({
  page,
  api
}) => {
  await openTemplates(page, api)
  await page.getByRole('button', { name: '更多', exact: true }).hover()
  await page.getByRole('menuitem', { name: '预览模版' }).click()
  const dialog = page.locator('.mail-preview-dialog')
  const frame = dialog.locator('iframe')
  await expect(frame.contentFrame().getByText('预览正文')).toBeVisible()
  await expect(frame).toHaveJSProperty('clientWidth', 640)
  for (const width of [1440, 390]) {
    await page.setViewportSize({ width, height: 820 })
    await expect(dialog).toBeInViewport({ ratio: 0.99 })
    await capture('preview-' + width, dialog)
    const header = await dialog.evaluate((el) => {
      const rect = el.getBoundingClientRect()
      const tabs = el.querySelector('.mail-preview__devices')!.getBoundingClientRect()
      const title = el.querySelector('.el-dialog__title')!.getBoundingClientRect()
      return {
        center: Math.abs(rect.x + rect.width / 2 - tabs.x - tabs.width / 2),
        gap: tabs.top - title.bottom
      }
    })
    expect(header.center).toBeLessThan(1)
    expect(header.gap).toBeGreaterThan(0)
    for (const [name, target] of sizes) {
      const motion = await dialog.evaluateHandle((el) => {
        const iframe = el.querySelector('iframe')!
        const card = iframe.parentElement!
        const stage = card.parentElement!
        const sample = { widths: [iframe.clientWidth], clipped: false, reloaded: false }
        const { promise: finished, resolve } = Promise.withResolvers<void>()
        const onLoad = () => {
          sample.reloaded = true
        }
        iframe.addEventListener('load', onLoad)
        function tick() {
          const box = card.getBoundingClientRect()
          const area = stage.getBoundingClientRect()
          if (
            box.width > area.width + 1 ||
            Math.abs(box.height - area.height) > 1 ||
            Math.abs(box.left + box.width / 2 - area.left - area.width / 2) > 1
          )
            sample.clipped = true
          if (el.querySelector('iframe') !== iframe) sample.reloaded = true
          sample.widths.push(iframe.clientWidth)
          if (card.getAnimations().length) requestAnimationFrame(tick)
          else {
            iframe.removeEventListener('load', onLoad)
            resolve()
          }
        }
        el.addEventListener('click', () => requestAnimationFrame(tick), { once: true })
        return { sample, finished }
      })
      await dialog.getByRole('button', { name }).click()
      await expect(frame).toHaveJSProperty('clientWidth', target)
      const sample = await motion.evaluate(async ({ sample, finished }) => {
        await finished
        return sample
      })
      expect(sample.widths.at(-1)).toBe(target)
      expect(sample.clipped).toBe(false)
      expect(sample.reloaded).toBe(false)
      expect(new Set(sample.widths).size).toBeGreaterThan(2)
    }
  }
  await page.mouse.click(4, 4)
  await expect(dialog).toBeHidden()
})

test('editor keeps layer names and previews the selected paper without another switch', async ({
  page,
  api
}) => {
  await openTemplates(page, api)
  await page.getByRole('button', { name: '更多', exact: true }).hover()
  await page.getByRole('menuitem', { name: '查看模版' }).click()
  await page.setViewportSize({ width: 1920, height: 1080 })
  await page.getByText('图层', { exact: true }).click()
  const layers = page.locator('.mail-editor__layers')
  const label = layers.locator('.mail-editor__layer-label').first()
  await label.dblclick()
  const alias = 'Security notification — long layer name for a narrow sidebar'
  await layers.locator('input').fill(alias)
  await layers.locator('input').press('Enter')
  const badge = page.locator('.mail-editor__node-badge')
  for (const region of [label, badge]) {
    await expect(region).toHaveText(alias)
    await expect
      .poll(() =>
        region.locator('.mail-layer-name__track').evaluate((el) => el.getAnimations().length)
      )
      .toBeGreaterThan(0)
  }
  for (const [name, width] of sizes) {
    await page.locator('.mail-editor__toolbar').getByRole('button', { name, exact: true }).click()
    await expect(page.locator('.mail-editor__paper')).toHaveJSProperty('clientWidth', width)
    await page.getByText('预览', { exact: true }).click()
    const dialog = page.locator('.mail-preview-dialog')
    await expect(dialog.locator('iframe')).toHaveJSProperty('clientWidth', width)
    await expect(dialog.locator('.viewport-switch')).toHaveCount(0)
    await dialog.locator('.el-dialog__footer button').click()
    await expect(dialog).toBeHidden()
    await expect(label).toHaveText(alias)
  }
})
