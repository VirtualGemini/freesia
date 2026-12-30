import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require('jsdom')
const { window } = new JSDOM('<main></main>', { url: 'https://app.invalid/' })
// jsdom does not implement canvas. Use the table's normal text-width fallback.
window.HTMLCanvasElement.prototype.getContext = () => null
const frames = []
Object.assign(globalThis, {
  window,
  document: window.document,
  innerWidth: window.innerWidth,
  innerHeight: window.innerHeight,
  SVGElement: window.SVGElement,
  HTMLElement: window.HTMLElement,
  Node: window.Node,
  MutationObserver: window.MutationObserver,
  getComputedStyle: window.getComputedStyle,
  Element: window.Element,
  history: window.history,
  requestAnimationFrame: (fn) => frames.push(fn)
})
const vue = require('vue')
const { createApp, h, nextTick, ref } = vue
const { createMemoryHistory, createRouter } = require('vue-router')
const { compileScript, parse, registerTS } = require('@vue/compiler-sfc')
const ts = require('typescript')
registerTS(() => ts)

async function settle(inspect = () => {}) {
  await nextTick()
  inspect()
  while (frames.length) {
    for (const fn of frames.splice(0)) fn()
    await nextTick()
    inspect()
  }
}

// Exercise the layout with Vue Router, Transition and KeepAlive all mounted together.
const visibility = require('../../../../../hooks/core/useSearchBarVisibility.ts')
function loadLayout(settings, worktabs) {
  worktabs.opened ??= ref([])
  const url = new URL('../index.vue', import.meta.url)
  const source = readFileSync(url, 'utf8').replace('import.meta.env.VITE_OPEN_ROUTE_INFO', 'false')
  const { descriptor } = parse(source, { filename: url.pathname })
  const script = compileScript(descriptor, { id: 'layout', inlineTemplate: true }).content
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const mocks = {
    '@/hooks/core/useSearchBarVisibility': visibility,
    '@/hooks/core/useCommon': {
      useCommon: () => ({ scrollToTop: () => (document.querySelector('main').scrollTop = 0) })
    },
    '@/hooks/core/useLayoutHeight': {
      useAutoLayoutHeight: () => ({ containerMinHeight: ref('') })
    },
    '@/store/modules/setting': { useSettingStore: () => settings },
    '@/store/modules/worktab': { useWorktabStore: () => worktabs }
  }
  const auto = ['ref', 'shallowRef', 'computed', 'watch', 'nextTick', 'onMounted']
  const exports = {}
  compileFunction(outputText, ['require', 'exports', 'storeToRefs', ...auto])(
    (name) => mocks[name] ?? require(name),
    exports,
    (store) => store,
    ...auto.map((name) => vue[name])
  )
  return exports.default
}

test('search visibility follows open tabs, not page instances or route queries', async (t) => {
  const paths = ['/archive', '/role', '/login']
  const worktabs = { opened: ref(paths.map((path) => ({ path }))), keepAliveExclude: ref([]) }
  const settings = { pageTransition: ref('fade'), containerWidth: ref('100%'), refresh: ref(false) }
  const router = createRouter({
    history: createMemoryHistory(),
    routes: paths.map((path) => ({
      path,
      meta: { keepAlive: path === '/login' },
      component: {
        setup() {
          const visible = visibility.useSearchBarVisibility()
          return () =>
            h('button', { onClick: () => (visible.value = !visible.value) }, String(visible.value))
        }
      }
    }))
  })
  await router.push('/archive')
  const app = createApp(loadLayout(settings, worktabs))
  app
    .use(router)
    .component('FreesiaFestivalTextScroll', () => null)
    .mount('main')
  t.after(() => app.unmount())
  const button = () => document.querySelector('main button')
  async function visit(path, expected) {
    await router.push(path)
    await settle()
    assert.equal(button().textContent, String(expected))
  }
  await settle()
  button().click()
  await visit('/role', false)
  button().click()
  await visit('/login', false)
  await visit('/archive?page=2', true)
  await visit('/role', true)
  await visit('/login', false)
  worktabs.opened.value = [{ path: '/login' }]
  await nextTick()
  worktabs.opened.value.push({ path: '/archive' }, { path: '/role' })
  await visit('/archive', false)
  await visit('/role', false)
})

test('a menu switch lays out one page at a time and preserves only cached tabs', async (t) => {
  const settings = {
    pageTransition: ref('slide-left'),
    containerWidth: ref('100%'),
    refresh: ref(false)
  }
  const worktabs = { keepAliveExclude: ref([]) }
  const makePage = (name) => ({ name, render: () => h('div', name) })
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/role', component: makePage('Role') },
      { path: '/files', component: makePage('FileManage'), meta: { keepAlive: true } },
      { path: '/templates', component: makePage('EmailTemplate'), meta: { keepAlive: true } }
    ]
  })
  await router.push('/role')
  const app = createApp(loadLayout(settings, worktabs))
  app.use(router).component('FreesiaFestivalTextScroll', () => null)
  app.mount('main')
  t.after(() => app.unmount())
  const current = () => document.querySelector('.freesia-page-view')
  async function visit(path, page) {
    const previous = current()
    const main = document.querySelector('main')
    main.scrollTop = 500
    await router.push(path)
    await nextTick()
    assert.ok(previous.classList.contains(`${settings.pageTransition.value}-leave-active`))
    assert.equal(document.querySelectorAll('.freesia-page-view').length, 1, path)
    await settle(() => {
      assert.equal(main.scrollTop, current() === previous ? 500 : 0, path)
    })
    assert.equal(current().textContent, page)
    return current()
  }
  await settle()
  const role = current()
  const files = await visit('/files', 'FileManage')
  settings.pageTransition.value = 'fade'
  assert.notEqual(await visit('/role', 'Role'), role)
  assert.equal(await visit('/files', 'FileManage'), files)
  const templates = await visit('/templates', 'EmailTemplate')
  assert.equal(await visit('/files', 'FileManage'), files)
  worktabs.keepAliveExclude.value = ['EmailTemplate']
  await nextTick()
  worktabs.keepAliveExclude.value = []
  assert.notEqual(await visit('/templates', 'EmailTemplate'), templates)
})

// Keep the real menu lifecycle, request state and empty slot. Only the network,
// session, unrelated dialogs and column layout are replaced in this fixture.
const listPaths = [
  '/mail/mail-record',
  '/mail/mail-account',
  '/mail/mail-group',
  '/storage/file-config',
  '/mail/mail-template'
]
function mountLists(t, { cacheAccounts = false } = {}) {
  const sourceRoot = new URL('../../../../../', import.meta.url)
  const requests = []
  const request = (name) => (params) =>
    new Promise((resolve, reject) => requests.push({ name, params, resolve, reject }))
  const noop = () => null
  const tKey = (key) => (key === 'table.emptyText' ? '暂无数据' : key)
  const labels = { useMailLabels: () => ({}) }
  const metadata = () => ({ languages: [], sendTypes: [], templateTypes: [] })
  const mocks = {
    '@/hooks/core/useSearchBarVisibility': visibility,
    'vue-i18n': { useI18n: () => ({ t: tKey, te: () => true, locale: ref('zh') }) },
    pinia: { storeToRefs: (value) => value },
    '@/store/modules/table': {
      useTableStore: () => ({
        isFullScreen: ref(false),
        isZebra: ref(false),
        isHeaderBackground: ref(false),
        isBorder: ref(false),
        tableSize: ref('default')
      })
    },
    '@/router/guards/beforeEach': { refreshDynamicNavigation: noop },
    '@/store/modules/user': { useAccountStore: () => ({ info: { accountId: 'test' } }) },
    '@/hooks/core/useCommon': { useCommon: () => ({ scrollToTop: noop }) },
    '@/hooks/core/useAuth': { useAuth: () => ({ hasAuth: (key) => key.endsWith(':query') }) },
    '@/utils/http/browser-session': {
      browserSessionId: ref('test'),
      isSessionLoggingOut: ref(false)
    },
    './useTableColumns': { useTableColumns: () => ({ columns: ref([]), columnChecks: ref([]) }) },
    '@/api/mailRecord': {
      fetchMailRecordPage: request('mail-record'),
      mailPurposes: [],
      mailResults: []
    },
    '@/api/mail': {
      fetchMailAccountPage: request('mail-account'),
      fetchMailGroupPage: request('mail-group')
    },
    '@/api/file': {
      fetchFileConfigList: request('file-config'),
      fetchSupportedFileStorages: async () => [],
      fetchFileList: request('file-manage'),
      fetchFileTypes: async () => []
    },
    '@/api/mailTemplate': {
      fetchMailTemplatePage: request('mail-template'),
      fetchMailTemplateMetadata: async () => metadata()
    },
    '@/api/system-manage': { fetchGetAccountList: request('account') },
    './modules/user-search.vue': ({ onSearch }) =>
      h('button', { class: 'offline', onClick: () => onSearch({ activeStatus: '2' }) }),
    '@/api/organization': { getOrganizations: request('organization') },
    './presentation': labels,
    '../mail-record/presentation': labels,
    './use-tab-drafts': {
      useMailOwner: () => ref({ account: 'test', session: 'test' }),
      useTabDrafts: () => ({ live: () => true, read: noop, close: noop })
    },
    './metadata': { createEmptyMailTemplateMetadata: metadata },
    '@/utils/sys': {},
    '@/utils/time': {},
    '@/utils/http/error': {},
    './form': {},
    './download': {},
    '@vueuse/core': { ...require('@vueuse/core'), useMediaQuery: () => ref(false) }
  }
  const auto = [
    'ref',
    'shallowRef',
    'computed',
    'watch',
    'reactive',
    'onMounted',
    'onActivated',
    'onDeactivated',
    'onBeforeUnmount',
    'defineComponent',
    'h',
    'nextTick'
  ]
  function load(relative) {
    const url = new URL(relative, sourceRoot)
    const source = readFileSync(url, 'utf8')
    const script = relative.endsWith('.vue')
      ? compileScript(parse(source, { filename: url.pathname }).descriptor, {
          id: 'test-lists',
          inlineTemplate: true
        }).content
      : source
    const { outputText } = ts.transpileModule(script, {
      compilerOptions: {
        target: ts.ScriptTarget.ES2022,
        module: ts.ModuleKind.CommonJS,
        esModuleInterop: true
      }
    })
    const exports = {}
    const local = createRequire(url)
    compileFunction(outputText, ['require', 'exports', ...auto], { filename: url.pathname })(
      (key) => mocks[key] ?? (key.endsWith('.vue') ? noop : local(key)),
      exports,
      ...auto.map((key) => vue[key])
    )
    return exports
  }
  mocks['@/components/core/forms/freesia-button-more/operation-column'] = load(
    'components/core/forms/freesia-button-more/operation-column.ts'
  )
  labels.instant = load('utils/time.ts').pickerInstant
  mocks['@/hooks/core/useTableColumns'] = mocks['./useTableColumns']
  mocks['@/hooks/core/useOverlayRules'] = load('hooks/core/useOverlayRules.ts')
  mocks['@/hooks/core/useFormSubmission'] = load('hooks/core/useFormSubmission.ts')
  mocks['@/hooks/core/useOverlayPreparation'] = load('hooks/core/useOverlayPreparation.ts')
  mocks['@/hooks/core/useFilterOptions'] = load('hooks/core/useFilterOptions.ts')
  mocks['@/hooks/core/useTable'] = load('hooks/core/useTable.ts')
  mocks['@/components/core/base/freesia-overflow-tooltip/index.vue'] = load(
    'components/core/base/freesia-overflow-tooltip/index.vue'
  )
  const Table = load('components/core/tables/freesia-table/index.vue').default
  mocks['../freesia-table/index.vue'] = Table
  mocks['@/components/core/tables/freesia-tree-table/index.vue'] = load(
    'components/core/tables/freesia-tree-table/index.vue'
  ).default
  mocks['./FileConfigDialog.vue'] = load('views/config/file-config/FileConfigDialog.vue').default
  mocks['./MailTemplatePage.vue'] = load('views/config/mail-template/MailTemplatePage.vue').default
  const modules = [
    load('router/modules/mail.ts').mailRoutes,
    load('router/modules/storage.ts').storageRoutes
  ]
  const views = new Map(
    modules.flatMap((root) =>
      root.children.map((child) => [`${root.path}/${child.path}`, child.component])
    )
  )
  const paths = [...listPaths, '/system/account', '/system/organization', '/storage/file-manage']
  const routes = paths.map((path) => ({
    path,
    component: load(`views${views.get(path) ?? path}/index.vue`).default,
    meta: {
      keepAlive: path === '/system/account' ? cacheAccounts : path !== '/system/organization'
    }
  }))
  routes.push({ path: '/other', component: { render: () => h('div', 'Other menu') } })
  const router = createRouter({ history: createMemoryHistory(), routes })
  const settings = {
    pageTransition: ref('slide-left'),
    containerWidth: ref('100%'),
    refresh: ref(false)
  }
  const app = createApp(loadLayout(settings, { keepAliveExclude: ref([]) }))
  const root = document.createElement('main')
  document.body.append(root)
  t.after(() => {
    app.unmount()
    root.remove()
    frames.length = 0
  })
  for (const name of [
    'FreesiaFestivalTextScroll',
    'FreesiaForm',
    'ElDialog',
    'ElTableColumn',
    'ElSpace',
    'ElButton'
  ])
    app.component(name, noop)
  app.component('FreesiaTableHeader', ({ onRefresh }) =>
    h('button', { class: 'refresh', onClick: () => onRefresh() })
  )
  app.component('ElPagination', ({ disabled, onCurrentChange }) =>
    [2, 3].map((page) =>
      h('button', { class: `page-${page}`, disabled, onClick: () => onCurrentChange(page) })
    )
  )
  app.component('FreesiaSearchBar', ({ onSearch, onReset }) =>
    h('section', [
      h('button', {
        class: 'group-search',
        onClick: () =>
          onSearch({
            name: ' Team ',
            createTimeRange: ['1735689600000', '1735776000000'],
            updateTimeRange: ['1735862400000', '1735948800000']
          })
      }),
      h('button', { class: 'group-reset', onClick: onReset })
    ])
  )
  app.component('ElCard', (_, { slots }) => h('div', slots.default?.()))
  app.directive('stable-loading', {})
  app.directive('ripple', {})
  app.component('FreesiaTable', Table)
  const { ElTable, ElEmpty, localeContextKey } = require('element-plus')
  app.provide(localeContextKey, ref(require('element-plus/lib/locale/lang/zh-cn.js').default))
  app.component('ElTable', ElTable)
  app.component('ElEmpty', ElEmpty)
  app.config.warnHandler = () => {}
  return { app, root, requests, router, settings, load, mocks }
}

test('tree folds ease forward and can reverse from the current reveal without snapping', async (t) => {
  const { app, root, router, mocks } = mountLists(t)
  const Tree = mocks['@/components/core/tables/freesia-tree-table/index.vue']
  const data = [{ id: 'a', children: [{ id: 'child' }] }, { id: 'b' }]
  const expandedKeys = ref(['a'])
  router.addRoute({
    path: '/tree',
    component: {
      render: () => h(Tree, { data, columns: [], expandedKeys: expandedKeys.value, onBranch() {} })
    }
  })
  await router.push('/tree')
  app.use(router).mount(root)
  await settle()
  const wrap = root.querySelector('.el-table__body-wrapper .el-scrollbar__wrap')
  wrap.style.setProperty('--freesia-expand-ms', '260')
  const rows = () => wrap.querySelectorAll('.el-table__body tr')
  assert.equal(rows().length, 3)
  const animations = []
  for (const row of rows()) {
    row.animate = (frames, timing) => {
      const { promise, resolve } = Promise.withResolvers()
      animations.push({ frames, timing, resolve })
      return {
        finished: promise,
        effect: { getComputedTiming: () => ({ progress: 0.75 }) },
        cancel: resolve
      }
    }
  }
  expandedKeys.value = []
  await settle()
  assert.deepEqual(
    animations[0].frames.map((frame) => frame.opacity),
    [1, 0]
  )
  assert.notEqual(animations[0].timing.direction, 'reverse')
  assert.equal(rows().length, 3)
  expandedKeys.value = ['a']
  await settle()
  const resumed = animations[2]
  assert.deepEqual(
    resumed.frames.map((frame) => frame.opacity),
    [0.25, 1]
  )
  assert.equal(resumed.timing.duration, 195)
  animations.forEach(({ resolve }) => resolve())
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(rows().length, 3)
  wrap.style.setProperty('--freesia-expand-ms', '0')
  expandedKeys.value = []
  await settle()
  assert.equal(rows().length, 2)
  assert.equal(animations.length, 4)
})

test('theme snapshots and fallback switches keep the loaded page mounted', async (t) => {
  const { app, root, requests, router, settings, load, mocks } = mountLists(t)
  await router.push('/mail/mail-record')
  app.use(router).mount(root)
  await settle()
  requests.shift().resolve({ records: [{ id: 'row' }], total: 1, page: 1, size: 20 })
  await new Promise((resolve) => setImmediate(resolve))
  const row = root.querySelector('.el-table__row')
  assert.ok(row)

  const store = {
    systemThemeType: 'light',
    systemThemeColor: '#9984E3',
    setGlopTheme: (mode) => (store.systemThemeType = mode),
    setElementTheme: () => {},
    reload: () => (settings.refresh.value = !settings.refresh.value)
  }
  mocks['@/store/modules/setting'] = { useSettingStore: () => store }
  mocks['@/store/modules/menu'] = { useMenuStore: () => ({}) }
  mocks['@/hooks/core/useCommon'] = load('hooks/core/useCommon.ts')
  mocks['@/enums/appEnum'] = load('enums/appEnum.ts')
  mocks['@/config'] = {
    systemThemeStyles: { light: { className: '' }, dark: { className: 'dark' } }
  }
  mocks['@/utils/ui'] = { isValidHexColor: () => true }
  mocks['@/utils/sys/logger'] = {}
  mocks['@/locales'] = {}
  mocks['@/hooks/core/useTheme'] = load('hooks/core/useTheme.ts')
  const { themeAnimation } = load('utils/ui/animation.ts')
  const wipes = []
  document.startViewTransition = (change) => {
    const { promise, resolve } = Promise.withResolvers()
    wipes.push({ update: Promise.resolve().then(change), finish: resolve })
    return { finished: promise }
  }
  t.after(() => {
    delete document.startViewTransition
  })
  themeAnimation()
  await wipes[0].update
  assert.equal(store.systemThemeType, 'dark')
  assert.ok(row.isConnected, 'the new snapshot must include the loaded row')
  await settle()
  const switching = () => document.documentElement.hasAttribute('data-theme-switching')
  assert.ok(switching(), 'do not restore transitions during the wipe')
  themeAnimation()
  await wipes[1].update
  wipes[0].finish()
  await settle()
  assert.ok(switching(), 'a superseded wipe must not release the current one')
  wipes[1].finish()
  await settle()
  assert.equal(switching(), false)
  assert.equal(store.systemThemeType, 'light')
  window.matchMedia = () => ({ matches: true })
  document.startViewTransition = () => assert.fail('reduced motion must not capture the page')
  themeAnimation()
  assert.equal(store.systemThemeType, 'dark')
  await settle()
  assert.equal(switching(), false)
  delete window.matchMedia
  delete document.startViewTransition
  themeAnimation()
  await settle()
  assert.equal(store.systemThemeType, 'light')
  assert.ok(row.isConnected)
  assert.equal(requests.length, 0)
})

test('only the first result of an active page reveals the table and pager', async (t) => {
  const { app, root, requests, router, settings } = mountLists(t)
  const pending = () => !!root.querySelector('.freesia-table > .is-awaiting-rows')
  const ready = () => !!root.querySelector('.freesia-table > .freesia-data-enter')
  const reply = async (records) => {
    const request = requests.shift()
    request.resolve({
      records,
      total: records.length ? 41 : 0,
      page: request.params.page,
      size: 20
    })
    await new Promise((resolve) => setImmediate(resolve))
  }
  await router.push('/mail/mail-group')
  app.use(router).mount(root)
  await settle()
  assert.ok(pending())
  assert.ok(!ready())
  assert.ok(root.querySelector('.with-page-motion'))
  await reply([{ id: 'first' }])
  assert.ok(ready())
  const pager = root.querySelector('.pagination')
  root.querySelector('.page-2').click()
  await settle()
  assert.ok(ready())
  await reply([{ id: 'next' }])
  assert.equal(root.querySelector('.pagination'), pager)
  await router.push('/other')
  await settle(() => {
    if (pager.isConnected) assert.ok(ready(), 'do not hide the departing rows')
  })
  await router.push('/mail/mail-group')
  await settle()
  assert.ok(pending())
  await reply([])
  assert.ok(ready())
  assert.ok(root.querySelector('.el-empty'))
  root.querySelector('.refresh').click()
  await settle()
  assert.ok(ready(), 'refreshing an empty result does not reset entry')
  await reply([{ id: 'after-refresh' }])
  assert.ok(ready())
  settings.pageTransition.value = ''
  await nextTick()
  assert.equal(root.querySelector('.with-page-motion'), null)
})

test('cached tables suspend layout work and remeasure on return or mobile breakpoints', async (t) => {
  const { app, root, router, mocks, load } = mountLists(t)
  const width = ref(1480)
  const data = ref([{ id: 'a' }])
  let scans = 0
  mocks['@/hooks/core/useViewportSize'] = { useViewportSize: () => ({ width }) }
  mocks['@/utils/time'].displayTimeZone = () => 'UTC'
  mocks['@/utils/table/column-width'] = {
    measureColumns: () => {
      scans++
      return [100]
    }
  }
  const Table = load('components/core/tables/freesia-table/index.vue').default
  const columns = [{ prop: 'id' }]
  router.addRoute({
    path: '/sizes',
    meta: { keepAlive: true },
    component: {
      render: () => h(Table, { columns, data: data.value, fitContentColumns: true })
    }
  })
  const original = Object.getOwnPropertyDescriptor(HTMLElement.prototype, 'offsetWidth')
  Object.defineProperty(HTMLElement.prototype, 'offsetWidth', {
    configurable: true,
    get() {
      return this.classList.contains('freesia-table') ? 800 : original.get.call(this)
    }
  })
  t.after(() => Object.defineProperty(HTMLElement.prototype, 'offsetWidth', original))
  await router.push('/sizes')
  app.use(router).mount(root)
  await settle()
  assert.equal(scans, 1)
  width.value = 1320
  await settle()
  assert.equal(scans, 1)
  width.value = 630
  await settle()
  assert.equal(scans, 2)
  data.value[0].id = 'longer value'
  await settle()
  assert.equal(scans, 3)
  await router.push('/other')
  await settle()
  width.value = 1480
  data.value[0].id = 'changed while inactive'
  await settle()
  assert.equal(scans, 3)
  await router.push('/sizes')
  await settle()
  assert.equal(scans, 4)
})

test('group searches replace both date ranges and reset pagination and filters', async (t) => {
  const { app, root, requests, router } = mountLists(t)
  await router.push('/mail/mail-group')
  app.use(router).mount(root)
  await settle()
  const reply = async () => {
    const request = requests.shift()
    request.resolve({ records: [{ id: 'row' }], total: 41, page: request.params.page, size: 20 })
    await new Promise((resolve) => setImmediate(resolve))
    return request.params
  }
  await reply()
  root.querySelector('.page-2').click()
  assert.equal((await reply()).page, 2)
  root.querySelector('.group-search').click()
  assert.deepEqual(await reply(), {
    page: 1,
    size: 20,
    name: 'Team',
    createTimeStart: '2025-01-01T00:00:00.000Z',
    createTimeEnd: '2025-01-02T00:00:00.000Z',
    updateTimeStart: '2025-01-03T00:00:00.000Z',
    updateTimeEnd: '2025-01-04T00:00:00.000Z'
  })
  root.querySelector('.group-reset').click()
  assert.deepEqual(await reply(), { page: 1, size: 20 })
})

test('switching between configuration lists or leaving them does not flash an empty result', async (t) => {
  const { app, root, requests, router, settings } = mountLists(t)
  const noEmptyMessage = (phase) => assert.doesNotMatch(root.textContent, /暂无数据/, phase)
  const flush = () => new Promise((resolve) => setImmediate(resolve))
  const finish = async (name, records = [{ id: 'row' }]) => {
    const pending = requests.shift()
    assert.equal(pending?.name, name)
    pending.resolve(
      name === 'organization' ? records : { records, total: records.length, page: 1, size: 20 }
    )
    await flush()
    if (records.length) assert.ok(root.querySelector('.el-table__row'), name)
  }
  await router.push('/mail/mail-record')
  app.use(router).mount(root)
  noEmptyMessage('initial render')
  await settle(() => noEmptyMessage('first query pending'))
  assert.equal(root.querySelector('.pagination'), null, 'no zero-total pager during initial load')
  await finish('mail-record')
  assert.ok(root.querySelector('.pagination'))
  async function visit(path) {
    const previous = router.currentRoute.value.path
    const page = root.querySelector('.freesia-page-view')
    const pager = page?.querySelector('.pagination')
    const row = page?.querySelector('.el-table__row')
    await router.push(path)
    await nextTick()
    assert.ok(root.querySelector(`.${settings.pageTransition.value}-leave-active`), previous)
    await settle(() => {
      noEmptyMessage(`${previous} → ${path}`)
      if (pager && page.isConnected) {
        assert.equal(page.querySelector('.pagination'), pager, `pager left early: ${previous}`)
        assert.equal(page.querySelector('.el-table__row'), row, `row left early: ${previous}`)
      }
    })
  }
  async function showList(path) {
    if (router.currentRoute.value.path === path) return
    await visit(path)
    if (requests.length) await finish(path.split('/').at(-1))
    // The template list can already be populated when its cached tab returns.
    assert.ok(root.querySelector('.el-table__row'), path)
  }
  for (const from of listPaths) {
    for (const to of listPaths) {
      if (to === from) continue
      await showList(from)
      await showList(to)
    }
    await showList(from)
    await showList('/system/account')
  }
  settings.pageTransition.value = 'fade'
  await showList('/mail/mail-account')
  await showList('/storage/file-manage')
  await showList('/storage/file-config')
  await showList('/system/organization')
  await showList('/mail/mail-template')
  await visit('/system/organization')
  await finish('organization', [])
  assert.equal(root.querySelector('.el-empty__description')?.textContent, '暂无数据')
  await router.push('/mail/mail-template')
  await settle()
  assert.ok(root.querySelector('.el-table__row'))
  await visit('/other')
  await visit('/mail/mail-record')
  // Late replies from a cancelled query must not end the new query or erase its rows.
  for (const outcome of ['resolve', 'reject']) {
    const old = requests.shift()
    assert.equal(old.name, 'mail-record')
    await visit('/other')
    await visit('/mail/mail-record')
    old[outcome](outcome === 'resolve' ? { records: [], total: 0 } : new Error('old request'))
    await flush()
    noEmptyMessage(`late ${outcome} after re-entry`)
  }
  const old = requests.shift()
  await visit('/other')
  await visit('/mail/mail-record')
  await finish('mail-record')
  old.reject(new Error('superseded query'))
  await flush()
  assert.ok(root.querySelector('.el-table__row'))
  await visit('/other')
  await visit('/mail/mail-record')
  assert.equal(root.querySelector('.pagination'), null, 'no stale pager on re-entry')
  await finish('mail-record', [])
  assert.equal(root.querySelector('.pagination'), null)
  assert.equal(root.querySelector('.el-empty__description')?.textContent, '暂无数据')
  assert.equal(requests.length, 0)
})

test('cached account tabs requery the same presence filter and page, even if its last row left', async (t) => {
  const { app, root, requests, router } = mountLists(t, { cacheAccounts: true })
  await router.push('/system/account')
  app.use(router).mount(root)
  await settle()
  async function reply(current, total, records, status = '2') {
    const request = requests.shift()
    assert.equal(request?.name, 'account')
    assert.equal(request.params.activeStatus ?? null, status)
    assert.equal(request.params.current, current)
    assert.equal(request.params.size, 20)
    request.resolve({ records, total, current, size: 20 })
    await new Promise((resolve) => setImmediate(resolve))
  }
  const first = Array.from({ length: 20 }, (_, id) => ({ id }))
  await reply(1, 21, first, null)
  root.querySelector('.offline').click()
  await reply(1, 21, first)
  root.querySelector('.page-2').click()
  await reply(2, 21, [{ id: 20 }])
  await router.push('/other')
  await settle()
  assert.equal(requests.length, 0)
  await router.push('/system/account')
  await settle()
  await reply(2, 21, [{ id: 21 }])
  root.querySelector('.refresh').click()
  await reply(2, 20, [])
  await reply(1, 20, first)
  assert.equal(root.querySelectorAll('.el-table__row').length, 20)
  root.querySelector('.refresh').click()
  await reply(1, 0, [])
  assert.equal(requests.length, 0)
})

test('rapid page changes fetch the last selection and ignore late results', async (t) => {
  const { app, root, requests, router } = mountLists(t)
  await router.push('/system/account')
  app.use(router).mount(root)
  await settle()
  const respond = async (request, count) => {
    request.resolve({
      records: Array.from({ length: count }, (_, id) => ({ id })),
      total: 42,
      current: request.params.current,
      size: 20
    })
    await new Promise((resolve) => setImmediate(resolve))
  }
  await respond(requests.shift(), 20)
  root.querySelector('.offline').click()
  await respond(requests.shift(), 20)
  const nextPage = root.querySelector('.page-3')
  root.querySelector('.page-2').click()
  await nextTick()
  assert.equal(root.querySelector('.page-3'), nextPage)
  assert.equal(nextPage.disabled, false, 'pending requests must not dim or lock other pages')
  nextPage.click()
  assert.deepEqual(
    requests.map(({ params }) => [params.current, params.activeStatus]),
    [
      [2, '2'],
      [3, '2']
    ]
  )
  await respond(requests.pop(), 2)
  await respond(requests.pop(), 20)
  assert.equal(root.querySelectorAll('.el-table__row').length, 2)
  root.querySelector('.page-2').click()
  const retry = requests.shift()
  assert.equal(retry?.params.current, 2)
  retry.reject(new Error('temporary failure'))
  await new Promise((resolve) => setImmediate(resolve))
  root.querySelector('.refresh').click()
  assert.equal(requests[0]?.params.current, 2)
  assert.equal(requests[0]?.params.activeStatus, '2')
  await respond(requests.shift(), 20)
  assert.equal(root.querySelectorAll('.el-table__row').length, 20)
})

test('refreshing a vanished page loads the last available page, including custom page keys', async (t) => {
  const { app, root, requests, router } = mountLists(t)
  await router.push('/mail/mail-record')
  app.use(router).mount(root)
  await settle()
  const answer = async (page, total, count) => {
    const request = requests.shift()
    assert.equal(request?.params.page, page)
    request.resolve({
      records: Array.from({ length: count }, (_, id) => ({ id })),
      total,
      page,
      size: 20
    })
    await new Promise((resolve) => setImmediate(resolve))
  }
  await answer(1, 41, 20)
  root.querySelector('.page-3').click()
  await answer(3, 41, 1)
  root.querySelector('.refresh').click()
  await answer(3, 15, 0)
  await answer(1, 15, 15)
  assert.equal(root.querySelectorAll('.el-table__row').length, 15)
  assert.equal(requests.length, 0)
})

test('text columns follow the longest value including collapsed descendants, without mutating column settings', () => {
  const { fitTextColumn } = require('@/utils/table/column-width')
  const columns = [
    { prop: 'name', minWidth: 240 },
    { prop: 'code', minWidth: 145 }
  ]
  const tree = [{ code: null }, { code: 'short', children: [{ code: 'W'.repeat(60) }] }]
  const measured = fitTextColumn(columns, 'code', tree, (row) => row.children)
  assert.equal(measured[0], columns[0])
  assert.ok(measured[1].minWidth > 800)
  assert.deepEqual(fitTextColumn(columns, 'code', tree), columns)
  assert.equal(columns[1].minWidth, 145)
})
