import { test as base, expect, type Locator } from '@playwright/test'

export { expect }

// No request may reach the development proxy or an external service.
export const test = base.extend<{ api: Map<string, unknown> }>({
  api: [
    async ({ context, baseURL }, use) => {
      const responses = new Map<string, unknown>()
      responses.set('GET /api/brand', { revision: 0, values: {} })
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

export function signIn(api: Map<string, unknown>, buttons: string[], menus = defaultMenus) {
  api.set('POST /api/session/activity', null)
  const expires = new Date(Date.now() + 3600000).toISOString()
  api.set('POST /api/auth/refresh', {
    token: 'fixture',
    sessionId: 'fixture',
    accessExpiresAt: expires,
    sessionExpiresAt: expires
  })
  api.set('GET /api/account/info', {
    accountId: '019ba000-0000-7000-8000-000000000001',
    username: 'operator',
    nickname: 'Operator',
    roles: [],
    buttons,
    permissions: buttons
  })
  api.set('GET /api/v3/system/menus/simple', menus)
}

const defaultMenus = [
  {
    path: '/system',
    name: 'System',
    component: '/index/index',
    meta: { title: '系统管理' },
    children: [
      {
        path: 'account',
        name: 'Account',
        component: '/system/account',
        meta: { title: '账号管理', keepAlive: true }
      }
    ]
  },
  {
    path: '/mail',
    name: 'Mail',
    component: '/index/index',
    meta: { title: '邮箱管理' },
    children: [
      {
        path: 'mail-template',
        name: 'EmailTemplate',
        component: '/config/mail-template',
        meta: { title: '邮件模版', keepAlive: true }
      }
    ]
  }
]

export function authorize(api: Map<string, unknown>, component: string, ...buttons: string[]) {
  const log = component.startsWith('/system/log/')
  const root = log ? '/log' : '/test'
  const path = log ? component.slice('/system/log/'.length) : 'page'
  signIn(api, buttons, [
    {
      path: root,
      name: 'Test',
      component: '/index/index',
      meta: { title: '测试' },
      children: [
        {
          path,
          name: 'TestPage',
          component,
          meta: { title: '权限测试', keepAlive: true }
        }
      ]
    }
  ])
  return '/#' + root + '/' + path
}
