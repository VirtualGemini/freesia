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
const titles = ['登录日志', '操作审计', 'Access Logs', '归档记录']
backendMenu.children.forEach((child, index) => (child.meta.title = titles[index]))
backendMenu.children[0].meta.authList = [
  { title: '归档登录日志', authMark: 'system:log:login:archive' }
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
    '@/utils/router': {},
    '@/utils/sys/logger': { logger: { error: assert.fail } }
  })
  return new MenuProcessor()
}

test('backend log titles and permissions survive path normalization verbatim', async () => {
  const [menu] = await processor(false).getMenuList()
  assert.equal(menu.meta.title, '日志管理')
  assert.deepEqual(menu.meta.titleI18n, {})
  assert.deepEqual(
    menu.children.map((child) => child.meta.title),
    titles
  )
  assert.equal(menu.children[0].meta.authList[0].title, '归档登录日志')
  assert.equal(menu.children[0].path, '/log/login')
  assert.equal(menu.redirect, '/log/login')
})

test('frontend routes keep their explicit translation keys', async () => {
  const [menu] = await processor(true).getMenuList()
  assert.equal(menu.meta.title, 'menus.log.title')
  assert.equal(menu.children[0].meta.title, 'menus.log.login')
})

test('the account center route uses a translated title in both languages', () => {
  const { authenticatedRoutes } = load('../routes/authenticatedRoutes.ts', {})
  const router = createRouter({ history: createMemoryHistory(), routes: authenticatedRoutes })
  const { title } = router.resolve('/system/account-center').meta
  for (const [language, expected] of [
    ['zh', '账号中心'],
    ['en', 'Account center']
  ]) {
    const messages = require(`../../locales/langs/${language}.json`)
    assert.equal(
      title.split('.').reduce((entry, key) => entry[key], messages),
      expected
    )
  }
})

test('restored work tabs refresh stale translation keys and keep user-defined titles', () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [{ path: '/log/login', name: 'LoginLog', component: {}, meta: { title: '登录日志' } }]
  })
  const { useWorktabStore } = load('../../store/modules/worktab.ts', {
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

test('only confirmed log routes publish a work tab and title, even after a slow first visit', async () => {
  const pending = Promise.withResolvers()
  const started = Promise.withResolvers()
  const router = createRouter({
    history: createMemoryHistory(),
    routes: backendMenu.children.map(({ path, name, meta }, index) => ({
      path: `/log/${path}`,
      name,
      meta,
      component: async () => {
        if (index === 1) {
          started.resolve()
          await pending.promise
        }
        return { name }
      }
    }))
  })
  const tabs = []
  const pageTitles = []
  let scrolls = 0
  const { setupAfterEachGuard } = load('../guards/afterEach.ts', {
    '@/store/modules/setting': { useSettingStore: () => ({ showNprogress: false }) },
    '@/store/modules/user': { useUserStore: () => ({ isLogin: true }) },
    '@/utils/navigation/worktab': { setWorktab: (to) => tabs.push(to.path) },
    '@/utils/router': { setPageTitle: (to) => pageTitles.push(to.meta.title) },
    '@/utils/ui': {},
    '@/hooks/core/useCommon': { useCommon: () => ({ scrollToTop: () => scrolls++ }) },
    './beforeEach': { getPendingLoading: () => false, getRouteInitFailed: () => false }
  })
  setupAfterEachGuard(router)
  await router.push('/log/login')
  const slow = router.push('/log/operation')
  await started.promise
  assert.deepEqual(tabs, ['/log/login'])
  assert.deepEqual(pageTitles, [titles[0]])
  await router.push('/log/api')
  pending.resolve()
  assert.ok(await slow)
  assert.deepEqual(tabs, ['/log/login', '/log/api'])
  assert.deepEqual(pageTitles, [titles[0], titles[2]])
  assert.equal(scrolls, 0)
  await router.push('/log/operation')
  assert.equal(pageTitles.at(-1), titles[1])
  await router.push('/log/operation?traceId=example')
  assert.equal(scrolls, 1)
})

test('resolve literal names reactively, with regional fallback and multilingual search', () => {
  const locale = { value: 'en-US' }
  const { formatMenuTitle, matchesMenuTitle } = load('../../utils/router.ts', {
    '@/locales': { default: { global: { locale, te: () => true } }, $t: () => 'Static' },
    '@/config': {},
    '@/config/product': {},
    nprogress: {},
    'nprogress/nprogress.css': {}
  })
  const meta = { title: 'menus.original', titleI18n: { en: 'Account', zh: '  ' } }
  assert.equal(formatMenuTitle(meta.title), 'Static')
  assert.equal(formatMenuTitle(meta.title, meta.titleI18n), 'Account')
  locale.value = 'zh-CN'
  assert.equal(formatMenuTitle(meta.title, meta.titleI18n), meta.title)
  assert.ok(matchesMenuTitle(meta, 'ACCOUNT'))
  assert.ok(matchesMenuTitle(meta, 'original'))
})

test('title refresh retains route references and cannot add or change grants', () => {
  const current = [
    {
      id: '1',
      path: '/old',
      meta: { title: 'Before', authList: [{ id: 'a', title: 'Edit', authMark: 'edit' }] }
    }
  ]
  const { meta } = current[0]
  processor(false).refreshTitles(current, [
    { id: '2', meta: { title: 'Different' } },
    {
      id: '1',
      path: '/other',
      meta: {
        title: 'After',
        titleI18n: { zh: '名称' },
        authList: [
          { id: 'a', title: 'Update', titleI18n: {}, authMark: 'other' },
          { id: 'b', title: 'New grant' }
        ]
      }
    }
  ])
  assert.equal(current.length, 1)
  assert.equal(current[0].path, '/old')
  assert.equal(current[0].meta, meta)
  assert.deepEqual(meta, {
    title: 'After',
    titleI18n: { zh: '名称' },
    authList: [{ id: 'a', title: 'Update', titleI18n: {}, authMark: 'edit' }]
  })
})

test('closing tabs returns a navigation target only when needed and preserves pinned tabs and queries', () => {
  const { useWorktabStore } = load('../../store/modules/worktab.ts', {
    '@/utils/sys/logger': { logger: { error: assert.fail, warn() {} } }
  })
  const tabs = useWorktabStore(createPinia())
  const home = { path: '/home' }
  const pinned = { path: '/pinned', fixedTab: true }
  const list = { path: '/list', query: { page: '3' } }
  const detail = { path: '/detail' }
  tabs.opened = [pinned, home, list, detail]
  tabs.current = detail
  assert.equal(tabs.removeTab(pinned.path, home.path), undefined)
  assert.equal(tabs.removeTab(home.path, home.path), undefined)
  assert.deepEqual(tabs.removeTab(detail.path, home.path), list)
  assert.deepEqual(tabs.removeAll(home.path), pinned)
  assert.deepEqual(tabs.opened, [pinned])
  tabs.opened = [detail]
  tabs.current = detail
  assert.deepEqual(tabs.removeTab(detail.path, home.path), home)
  tabs.opened = [home, list]
  tabs.current = list
  assert.deepEqual(tabs.removeAll(home.path), home)
})

test('session navigation resets grants synchronously and rechecks peer login without losing the route', async () => {
  const { ref } = require('vue')
  const language = ref('zh')
  const titles = []
  const pendingRecovery = ref(false)
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/list', component: {} },
      { path: RoutesAlias.Login, name: 'Login', component: {} }
    ]
  })
  const path = '/list?page=3#detail'
  await router.push(path)
  let listener,
    resets = 0,
    visits = 0,
    session = {}
  router.beforeEach(() => {
    visits++
  })
  const account = {
    isLogin: true,
    info: {},
    endSession(status) {
      this.isLogin = false
      this.status = status
    },
    async restorePeerSession() {
      this.isLogin = true
      return true
    }
  }
  const { bindSessionNavigation } = load('../session.ts', {
    '@/locales': { currentLanguage: () => language.value },
    '@/store/modules/user': { useAccountStore: () => account },
    '@/utils/http/browser-session': {
      subscribeBrowserSession(fn) {
        listener = fn
        return () => {
          listener = null
        }
      },
      captureSession: () => session,
      isSameSession: (snapshot) => snapshot === session
    },
    '@/utils/http/pending-recovery': { pendingRecovery },
    '@/utils/router': { setPageTitle: (route) => titles.push(route.path) },
    './guards/beforeEach': { resetRouterState: () => resets++ },
    './routesAlias': { RoutesAlias }
  })
  const stop = bindSessionNavigation(router)
  const settle = () => new Promise((resolve) => setImmediate(resolve))
  language.value = 'en'
  assert.deepEqual(titles, ['/list'])
  listener({ type: 'boundary', peer: true })
  assert.equal(resets, 1)
  assert.equal(account.status, 'unknown')
  listener({ type: 'credentials', peer: true })
  session = {}
  await settle()
  assert.equal(visits, 0)
  listener({ type: 'credentials', peer: true })
  await settle()
  assert.equal(visits, 1)
  assert.equal(router.currentRoute.value.fullPath, path)
  pendingRecovery.value = true
  listener({ type: 'logout', peer: false })
  assert.equal(resets, 2)
  await settle()
  assert.equal(visits, 1)
  pendingRecovery.value = false
  account.isLogin = true
  listener({ type: 'logout', peer: true })
  assert.equal(account.status, 'anonymous')
  await settle()
  assert.equal(router.currentRoute.value.path, RoutesAlias.Login)
  assert.equal(router.currentRoute.value.query.redirect, path)
  stop()
  assert.equal(listener, null)
  language.value = 'zh'
  assert.equal(titles.length, 1)
})
