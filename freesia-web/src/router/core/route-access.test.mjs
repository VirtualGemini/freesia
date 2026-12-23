import assert from 'node:assert/strict'
import { test } from 'node:test'
import { RoutePermissionValidator as routes } from './RoutePermissionValidator.ts'
import { resolveHomePath } from '../../utils/navigation/route.ts'

const menu = [
  {
    path: '/system',
    meta: {},
    children: [{ path: '/system/account', meta: {}, component: '/system/account' }]
  }
]

test('a shared directory is not a wildcard grant for a revoked page or restored work tab', () => {
  const home = resolveHomePath(menu)
  assert.equal(home, '/system/account')
  assert.deepEqual(routes.validatePath('/system/role', menu, home), {
    path: home,
    hasPermission: false
  })
  assert.equal(routes.hasPermission('/system/account', menu), true)
  assert.equal(routes.hasPermission('/system/account/extra', menu), false)
  assert.equal(routes.hasPermission('/system/account', []), false)
})

test('declared dynamic segments match one segment, not an entire subtree', () => {
  const dynamic = [{ path: '/records/:id' }]
  assert.equal(routes.hasPermission('/records/42', dynamic), true)
  assert.equal(routes.hasPermission('/records/42/edit', dynamic), false)
})
