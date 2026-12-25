import { test as base, expect, type Locator } from '@playwright/test'

export { expect }

// No request may reach the development proxy or an external service.
export const test = base.extend<{ api: Map<string, unknown> }>({
  api: [
    async ({ context, baseURL }, use) => {
      const responses = new Map<string, unknown>()
      const errors: string[] = []
      context.on('weberror', (event) => errors.push(event.error().message))
      await context.route('**/*', async (route) => {
        const request = route.request()
        const { origin, pathname } = new URL(request.url())
        const key = request.method() + ' ' + pathname
        if (origin === baseURL) {
          if (!pathname.startsWith('/api/') && request.method() === 'GET') return route.continue()
          if (responses.has(key)) {
            return route.fulfill({ json: { code: 200, msg: 'OK', data: responses.get(key) } })
          }
          if (key === 'POST /api/auth/refresh') {
            return route.fulfill({
              status: 401,
              headers: { 'X-Trace-ID': 'browser-fixture' },
              json: { code: 10003, msg: 'Signed out', data: null }
            })
          }
        }
        errors.push('Unexpected request: ' + key)
        await route.abort()
      })
      await use(responses)
      expect(errors).toEqual([])
    },
    { auto: true }
  ]
})

export async function capture(name: string, region: Locator) {
  await region.screenshot({ path: test.info().outputPath(name + '.png') })
}
