import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const { window } = new JSDOM('', { pretendToBeVisual: true })
for (const key of [
  'window',
  'document',
  'Node',
  'Element',
  'SVGElement',
  'HTMLElement',
  'requestAnimationFrame'
]) {
  Object.defineProperty(globalThis, key, { configurable: true, value: window[key] })
}
const vue = require('vue')
const { createApp, reactive, h, nextTick } = vue
const { ElTree } = require('element-plus')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const url = new URL('./role-rights-fields.vue', import.meta.url)
const { descriptor } = parse(readFileSync(url, 'utf8'), { filename: url.pathname })
const source = compileScript(descriptor, { id: 'rights', inlineTemplate: true }).content
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
})
const mocks = {
  './windowed-rights.vue': { default: () => null },
  '@/utils/router': { formatMenuTitle: (title) => title },
  '@/components/core/base/freesia-spring-highlight/directive': { vSpring: {} },
  'vue-i18n': { useI18n: () => ({ t: (key) => key }) }
}
const component = {}
compileFunction(outputText, ['require', 'exports', 'ref', 'computed', 'watch'])(
  (key) => mocks[key] ?? require(key),
  component,
  vue.ref,
  vue.computed,
  vue.watch
)

const org = (id, ...children) => ({ id, name: id, children })
const permissions = [
  { id: 'directory', menuType: 'menu' },
  { id: 'page', parentId: 'directory', menuType: 'menu' },
  { id: 'query', parentId: 'page', menuType: 'button' },
  { id: 'edit', parentId: 'page', menuType: 'button' },
  { id: 'other', parentId: 'directory', menuType: 'menu' }
].map((item) => ({ title: item.id, ...item }))

async function mount(t, saved = {}, organizations = [], options = permissions) {
  const rights = reactive({
    dataScope: 'CUSTOM_ORGS',
    customOrganizationIds: [],
    menuIds: [],
    ...saved
  })
  const app = createApp(component.default, {
    modelValue: rights,
    organizations,
    permissions: options,
    ready: true
  })
  for (const name of ['ElTabs', 'ElTabPane', 'ElCollapseTransition'])
    app.component(name, (_, { slots }) => h('div', slots.default()))
  app.component('ElOption', () => null)
  app.component('ElSelect', () => null)
  app.component('ElTree', ElTree)
  const root = document.createElement('div')
  document.body.append(root)
  const fields = app.mount(root)
  t.after(() => {
    app.unmount()
    root.remove()
  })
  await nextTick()
  fields.toggleExpansion()
  await nextTick()
  const box = (id) =>
    root.querySelector(`[data-key="${id}"] > .el-tree-node__content .el-checkbox__input`)
  function state(id) {
    const classes = box(id).classList
    return classes.contains('is-indeterminate')
      ? 'half'
      : classes.contains('is-checked')
        ? 'checked'
        : 'empty'
  }
  async function toggle(id) {
    box(id).querySelector('input').click()
    await nextTick()
    await nextTick()
  }
  return { rights, fields, state, toggle }
}

test('a sole child never grants either ancestor, even after saving and reopening', async (t) => {
  const tree = [org('root', org('parent', org('child')))]
  const { rights, toggle, state } = await mount(t, {}, tree)
  await toggle('child')
  assert.deepEqual(rights.customOrganizationIds, ['child'])
  assert.equal(state('parent'), 'half')
  assert.equal(state('root'), 'half')
  const reopened = await mount(t, rights, tree)
  assert.equal(reopened.state('child'), 'checked')
  assert.equal(reopened.state('parent'), 'half')
  await reopened.toggle('parent')
  assert.deepEqual(reopened.rights.customOrganizationIds, ['parent', 'child'])
  assert.equal(reopened.state('root'), 'half')
})

test('selecting all siblings individually does not restore a cleared parent grant', async (t) => {
  const tree = [org('parent', org('a'), org('b')), org('outside')]
  const { rights, toggle, state } = await mount(t, { customOrganizationIds: ['outside'] }, tree)
  await toggle('parent')
  assert.deepEqual(rights.customOrganizationIds, ['parent', 'a', 'b', 'outside'])
  await toggle('a')
  assert.deepEqual(rights.customOrganizationIds, ['b', 'outside'])
  await toggle('a')
  assert.equal(state('parent'), 'half')
  assert.deepEqual(rights.customOrganizationIds, ['a', 'b', 'outside'])
  await toggle('parent')
  await toggle('parent')
  assert.deepEqual(rights.customOrganizationIds, ['outside'])
})

test('saved organization grants do not cascade to new children', async (t) => {
  const { state, rights, toggle } = await mount(t, { customOrganizationIds: ['parent', 'a'] }, [
    org('parent', org('a'), org('new')),
    org('outside')
  ])
  assert.equal(state('new'), 'empty')
  await toggle('outside')
  assert.deepEqual(rights.customOrganizationIds, ['parent', 'a', 'outside'])
})

test('partial menu paths round trip without sibling actions or losing disabled bindings', async (t) => {
  const { rights, toggle } = await mount(t, { menuIds: ['disabled'] })
  await toggle('query')
  assert.deepEqual(rights.menuIds, ['disabled', 'directory', 'page', 'query'])
  const reopened = await mount(t, rights)
  assert.equal(reopened.state('directory'), 'half')
  assert.equal(reopened.state('page'), 'half')
  assert.equal(reopened.state('edit'), 'empty')
  await reopened.toggle('query')
  assert.deepEqual(reopened.rights.menuIds, ['disabled'])
  reopened.fields.toggleSelection()
  assert.equal(reopened.fields.selectedAll, true)
  reopened.fields.toggleSelection()
  assert.deepEqual(reopened.rights.menuIds, ['disabled'])
})

test('a path cannot silently grant a separate parent permission', async (t) => {
  const options = permissions.map((item) =>
    item.id === 'page' ? { ...item, authMark: 'custom:page:manage' } : item
  )
  const { rights, toggle } = await mount(t, {}, [], options)
  await toggle('query')
  assert.deepEqual(rights.menuIds, ['directory', 'query'])
})
