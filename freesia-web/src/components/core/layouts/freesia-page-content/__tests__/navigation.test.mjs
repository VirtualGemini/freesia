import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const { window } = new JSDOM('<main></main>', { url: 'https://app.invalid/' })
// jsdom does not implement canvas. Use the table's normal text-width fallback.
window.HTMLCanvasElement.prototype.getContext = () => null
const frames = []
Object.assign(globalThis, {
  window,
  document: window.document,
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
function loadLayout(settings, worktabs) {
  const url = new URL('../index.vue', import.meta.url)
  const source = readFileSync(url, 'utf8').replace('import.meta.env.VITE_OPEN_ROUTE_INFO', 'false')
  const { descriptor } = parse(source, { filename: url.pathname })
  const script = compileScript(descriptor, { id: 'layout', inlineTemplate: true }).content
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const mocks = {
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
    await router.push(path)
    await nextTick()
    assert.ok(previous.classList.contains(`${settings.pageTransition.value}-leave-active`))
    assert.equal(document.querySelectorAll('.freesia-page-view').length, 1, path)
    await settle()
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
const configMenus = ['mail-record', 'mail-account', 'file-config', 'mail-template']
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
    '@/api/mail': { fetchMailAccountPage: request('mail-account') },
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
  mocks['@/hooks/core/useTable'] = load('hooks/core/useTable.ts')
  const Table = load('components/core/tables/freesia-table/index.vue').default
  mocks['./MailTemplatePage.vue'] = load('views/config/mail-template/MailTemplatePage.vue').default
  const paths = [
    ...configMenus.map((name) => `config/${name}`),
    'system/account',
    'system/organization',
    'system/file-manage'
  ]
  const routes = paths.map((path) => ({
    path: '/' + path,
    component: load(`views/${path}/index.vue`).default,
    meta: { keepAlive: path === 'system/account' ? cacheAccounts : path !== 'system/organization' }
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
    'ElDialog',
    'ElTableColumn',
    'ElSpace',
    'ElButton'
  ])
    app.component(name, noop)
  app.component('FreesiaTableHeader', ({ onRefresh }) =>
    h('button', { class: 'refresh', onClick: () => onRefresh() })
  )
  app.component('ElPagination', ({ onCurrentChange }) =>
    [2, 3].map((page) =>
      h('button', { class: `page-${page}`, onClick: () => onCurrentChange(page) })
    )
  )
  app.component('FreesiaSearchBar', () => h('section'))
  app.component('ElCard', (_, { slots }) => h('div', slots.default?.()))
  app.directive('loading', {})
  app.directive('ripple', {})
  app.component('FreesiaTable', Table)
  const { ElTable, ElEmpty, localeContextKey } = require('element-plus')
  app.provide(localeContextKey, ref(require('element-plus/lib/locale/lang/zh-cn.js').default))
  app.component('ElTable', ElTable)
  app.component('ElEmpty', ElEmpty)
  app.config.warnHandler = () => {}
  return { app, root, requests, router, settings }
}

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
  await router.push('/config/mail-record')
  app.use(router).mount(root)
  noEmptyMessage('initial render')
  await settle(() => noEmptyMessage('first query pending'))
  await finish('mail-record')
  async function visit(path) {
    const previous = router.currentRoute.value.path
    await router.push(path)
    await nextTick()
    assert.ok(root.querySelector(`.${settings.pageTransition.value}-leave-active`), previous)
    await settle(() => noEmptyMessage(`${previous} → ${path}`))
  }
  async function showList(path) {
    if (router.currentRoute.value.path === path) return
    await visit(path)
    if (requests.length) await finish(path.split('/').at(-1))
    // The template list can already be populated when its cached tab returns.
    assert.ok(root.querySelector('.el-table__row'), path)
  }
  for (const from of configMenus) {
    for (const to of configMenus) {
      if (to === from) continue
      await showList(`/config/${from}`)
      await showList(`/config/${to}`)
    }
    await showList(`/config/${from}`)
    await showList('/system/account')
  }
  settings.pageTransition.value = 'fade'
  await showList('/config/mail-account')
  await showList('/system/file-manage')
  await showList('/config/file-config')
  await showList('/system/organization')
  await showList('/config/mail-template')
  await visit('/system/organization')
  await finish('organization', [])
  assert.equal(root.querySelector('.el-table__empty-text')?.textContent, '暂无数据')
  await router.push('/config/mail-template')
  await settle()
  assert.ok(root.querySelector('.el-table__row'))
  await visit('/other')
  await visit('/config/mail-record')
  // Late replies from a cancelled query must not end the new query or erase its rows.
  for (const outcome of ['resolve', 'reject']) {
    const old = requests.shift()
    assert.equal(old.name, 'mail-record')
    await visit('/other')
    await visit('/config/mail-record')
    old[outcome](outcome === 'resolve' ? { records: [], total: 0 } : new Error('old request'))
    await flush()
    noEmptyMessage(`late ${outcome} after re-entry`)
  }
  const old = requests.shift()
  await visit('/other')
  await visit('/config/mail-record')
  await finish('mail-record')
  old.reject(new Error('superseded query'))
  await flush()
  assert.ok(root.querySelector('.el-table__row'))
  await visit('/other')
  await visit('/config/mail-record')
  await finish('mail-record', [])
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
  root.querySelector('.page-2').click()
  await nextTick()
  root.querySelector('.page-3').click()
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
  await router.push('/config/mail-record')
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
