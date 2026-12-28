import { capture, expect, test } from './fixtures'

test('mobile login switches language, theme and sign-in method without clipping', async ({
  page,
  api
}) => {
  api.set('GET /api/auth/access-config', {
    loginMethods: ['password', 'email_code'],
    forgotPasswordEnabled: true
  })
  api.set('POST /api/auth/login-code/send', null)
  await page.setViewportSize({ width: 375, height: 812 })
  await page.goto('/#/auth/login')
  const form = page.locator('.auth-right-wrap .form')
  const submit = form.locator('.el-button--primary')
  await expect(form.getByText('使用邮箱验证码登录')).toBeVisible()
  await expect(submit).toHaveCSS('color', 'rgb(255, 255, 255)')
  await expect(form.getByPlaceholder('账号或安全邮箱', { exact: true })).toBeVisible()
  await expect(form.getByPlaceholder('密码', { exact: true })).toBeVisible()
  await capture('light-zh', form)
  await page.locator('.language-btn').click()
  await page.getByText('English', { exact: true }).click()
  const link = form.getByRole('link', { name: 'Sign in with email code' })
  await expect(link).toBeVisible()
  await expect(page.locator('[data-language-reveal]')).toHaveCount(0)
  await expect(form.getByPlaceholder('Username or security email', { exact: true })).toBeVisible()
  await expect(form.getByPlaceholder('Password', { exact: true })).toBeVisible()
  await page.locator('.theme-btn').click()
  await expect(page.locator('html.dark:not([data-theme-switching])')).toHaveCount(1)
  await expect(submit).toHaveCSS('color', 'rgb(32, 25, 50)')
  await link.click()
  const send = form.locator('.code-send-btn')
  await expect(send).toBeEnabled()
  await expect(send).toBeInViewport({ ratio: 1 })
  const width = await send.evaluate((button) => button.clientWidth)
  expect(await send.evaluate((button) => button.scrollWidth)).toBeLessThanOrEqual(width)
  await expect(form.getByPlaceholder('Email', { exact: true })).toBeVisible()
  await expect(form.getByPlaceholder('Verification code', { exact: true })).toBeVisible()
  await capture('dark-en', form)
  await form.locator('input').first().fill('tester@example.test')
  await send.click()
  await expect(send).toHaveText(/^\d+s$/)
  await expect(send).toHaveJSProperty('clientWidth', width)
  await form.getByRole('link', { name: 'Sign in with password' }).click()
  await expect(link).toBeVisible()
})

test('switching language does not validate an untouched password reset form', async ({
  page,
  api
}) => {
  api.set('GET /api/auth/access-config', {
    loginMethods: ['password'],
    forgotPasswordEnabled: true
  })
  await page.goto('/#/auth/login')
  await page.locator('a[href*="forget-password"]').click()
  const form = page.locator('.auth-right-wrap form')
  await expect(form.locator('input')).toHaveCount(4)
  await page.locator('.language-btn').click()
  await page.getByText('English', { exact: true }).click()
  await expect(form.locator('input').first()).toHaveAttribute('placeholder', /email/i)
  await expect(page.locator('[data-language-reveal]')).toHaveCount(0)
  const errors = form.locator('.el-form-item.is-error')
  await expect(errors).toHaveCount(0)
  await form.locator('input').first().fill('invalid')
  await form.locator('input').nth(1).focus()
  await expect(errors).toHaveCount(1)
  await form.locator('.el-button--primary').click()
  await expect(errors).toHaveCount(4)
  await page.locator('.language-btn').click()
  await page.getByText('简体中文', { exact: true }).click()
  await expect(errors).toHaveCount(0)
  await expect(form.locator('input').first()).toHaveValue('invalid')
})

test('MFA language motion reveals labels without repainting the method controls', async ({
  page,
  api
}) => {
  api.set('GET /api/auth/access-config', {
    loginMethods: ['password'],
    forgotPasswordEnabled: true
  })
  api.set('POST /api/auth/login', {
    mfaChallenge: 'fixture',
    mfaMethods: ['totp', 'email', 'recovery'],
    expiresInSeconds: 300
  })
  await page.goto('/#/auth/login')
  const form = page.locator('.auth-right-wrap form')
  await form.getByPlaceholder('账号或安全邮箱', { exact: true }).fill('fixture')
  await form.getByPlaceholder('密码', { exact: true }).fill('fixture')
  const track = form.locator('.drag_verify')
  await track.locator('.dv_handler').dragTo(track, {
    targetPosition: { x: (await track.evaluate((el) => el.clientWidth)) - 2, y: 20 }
  })
  await form.locator('.el-button--primary').click()
  const group = form.getByRole('radiogroup')
  await expect(group).toBeVisible()
  await group.getByText('邮箱验证码').click()
  await form.getByRole('textbox').fill('123456')
  const transitions = await group.evaluateHandle((el) => {
    const properties: string[] = []
    el.addEventListener('transitionrun', (event) => {
      if (event instanceof TransitionEvent) properties.push(event.propertyName)
    })
    return properties
  })
  for (const [language, label] of [
    ['English', 'Email'],
    ['简体中文', '邮箱验证码']
  ]) {
    await page.locator('.language-btn').click()
    await page.getByText(language, { exact: true }).click()
    await expect(group.locator('[data-language-reveal]')).toHaveCount(3)
    await expect(group.locator('[data-language-reveal]')).toHaveCount(0)
    await expect(group.getByRole('radio', { name: label })).toBeChecked()
    await expect(form.getByRole('textbox')).toHaveValue('123456')
  }
  expect(await transitions.jsonValue()).not.toContain('-webkit-text-fill-color')
})
