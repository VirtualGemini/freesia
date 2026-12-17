import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'
import { createPinia } from 'pinia'
import { createMemoryHistory, createRouter } from 'vue-router'
import ts from 'typescript'
import { RoutesAlias } from '../routesAlias.ts'
import { logRoutes } from '../modules/log.ts'

const require = createRequire(import.meta.url)
function load(path, mocks) {
  const source = readFileSync(new URL(path, import.meta.url), 'utf8')
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const exports = {}
  compileFunction(outputText, ['require', 'exports', 'localStorage'])(
    (name) => mocks[name] ?? require(name),
    exports,
    {}
  )
  return exports
}

const backendMenu = structuredClone(logRoutes)
backendMenu.meta.title = '日志管理'
const titles = ['登录日志', '操作审计', 'Access Logs']
backendMenu.children.forEach((child, index) => (child.meta.title = titles[index]))
backendMenu.children[0].meta.authList = [
  { title: '删除登录日志', authMark: 'system:log:login:delete' }
]

function processor(isFrontendMode) {
  const { MenuProcessor } = load('./MenuProcessor.ts', {
    '@/store/modules/user': { useAccountStore: () => ({}) },
    '@/hooks/core/useAppMode': {
      useAppMode: () => ({ isFrontendMode: { value: isFrontendMode } })
    },
    '@/api/system-manage': { fetchGetMenuList: async () => [structuredClone(backendMenu)] },
    '../routes/asyncRoutes': { asyncRoutes: [logRoutes] },
    '../routesAlias': { RoutesAlias },
    '@/utils': {},
    '@/utils/sys/logger': { logger: { error: assert.fail } }
  })
  return new MenuProcessor()
}

test('backend log titles and permissions survive path normalization verbatim', async () => {
  const [menu] = await processor(false).getMenuList()
  assert.equal(menu.meta.title, '日志管理')
  assert.deepEqual(
    menu.children.map((child) => child.meta.title),
    titles
  )
  assert.equal(menu.children[0].meta.authList[0].title, '删除登录日志')
  assert.equal(menu.children[0].path, '/log/login')
  assert.equal(menu.redirect, '/log/login')
})

test('frontend routes keep their explicit translation keys', async () => {
  const [menu] = await processor(true).getMenuList()
  assert.equal(menu.meta.title, 'menus.log.title')
  assert.equal(menu.children[0].meta.title, 'menus.log.login')
})

test('restored work tabs refresh stale translation keys and keep user-defined titles', () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/log/login', name: 'LoginLog', component: {}, meta: { title: '登录日志' } }]
  })
  const { useWorktabStore } = load('../../store/modules/worktab.ts', {
    '@/router': { router },
    '@/hooks/core/useCommon': {},
    '@/utils/sys/logger': { logger: { error: assert.fail, warn: assert.fail } }
  })
  const tabs = useWorktabStore(createPinia())
  tabs.current = { path: '/log/login', name: 'LoginLog', title: 'menus.log.login' }
  tabs.opened = [{ ...tabs.current, customTitle: 'My history' }]
  tabs.validateWorktabs(router)
  assert.equal(tabs.opened[0].title, '登录日志')
  assert.equal(tabs.current.title, '登录日志')
  assert.equal(tabs.opened[0].customTitle, 'My history')
})
