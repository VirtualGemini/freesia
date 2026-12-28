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
