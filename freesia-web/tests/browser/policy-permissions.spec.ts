import { authorize, expect, test } from './fixtures'

for (const canChangeEmail of [false, true]) {
  test(
    'access control restricts each switch independently: email=' + canChangeEmail,
    async ({ api, page }) => {
      const url = authorize(
        api,
        '/settings/access-control',
        'settings:access-control:query',
        ...(canChangeEmail ? ['settings:access-control:email-login'] : [])
      )
      api.set('GET /api/settings/access-control', {
        passwordLoginEnabled: true,
        emailLoginEnabled: false,
        forgotPasswordEnabled: true
      })
      await page.goto(url)
      const switches = page.locator('.vs-list').getByRole('switch')
      await expect(switches).toHaveCount(3)
      await expect(switches.first()).toBeDisabled()
      await expect(switches.nth(1)).toBeEnabled({ enabled: canChangeEmail })
      await expect(switches.last()).toBeDisabled()
      if (canChangeEmail) {
        api.set('PUT /api/settings/access-control/email-login', true)
        const saved = page.waitForResponse('**/api/settings/access-control/email-login')
        await page.locator('.ac-section .el-switch').nth(1).click()
        expect((await saved).ok()).toBeTruthy()
        await expect(switches.nth(1)).toBeChecked()
      }
    }
  )
}

test('verification query cannot change a scene or the source IP limit', async ({ api, page }) => {
  const url = authorize(api, '/settings/verification-settings', 'system:verification:query')
  api.set('GET /api/settings/verification-settings', [
    { sceneKey: 'password', maxAttempts: 5, windowSeconds: 300, recoverySeconds: 600 }
  ])
  api.set('GET /api/settings/verification-ip', { maxRequests: 100, windowSeconds: 60 })
  await page.goto(url)
  const form = page.locator('.vs-list')
  await expect(form.getByRole('spinbutton')).toHaveCount(5)
  await expect(form.getByRole('checkbox')).toBeDisabled()
  await expect(form.locator('input:enabled')).toHaveCount(0)
  await expect(form.locator('.vs-section__head button')).toHaveCount(0)
})

for (const edit of [false, true]) {
  test(
    'log settings isolate retention, cleanup and archive grants: cleanup=' + edit,
    async ({ api, page }) => {
      const url = authorize(
        api,
        '/settings/log-settings',
        'settings:log:query',
        ...(edit ? ['settings:log:cleanup'] : [])
      )
      api.set('GET /api/settings/log', {
        policy: {
          retentionDays: 180,
          cleanupDays: 200,
          cleanupEnabled: true,
          autoArchive: false,
          configId: null
        },
        nextCleanupAt: '2026-01-11T03:00:00Z',
        destinations: []
      })
      await page.goto(url)
      const form = page.locator('.vs-list')
      await expect(form.getByRole('spinbutton')).toHaveCount(2)
      await expect(form.getByRole('spinbutton').first()).toBeDisabled()
      await expect(form.getByRole('spinbutton').last()).toBeEnabled({ enabled: edit })
      await expect(form.getByRole('switch').first()).toBeEnabled({ enabled: edit })
      await expect(form.getByRole('switch').last()).toBeDisabled()
      await expect(form.getByRole('combobox')).toBeDisabled()
      await expect(form.locator('.vs-section__head button')).toHaveCount(edit ? 1 : 0)
      if (edit)
        await expect(
          form.locator('.vs-section').nth(1).getByRole('button', { name: /保存/ })
        ).toBeVisible()
    }
  )
}
