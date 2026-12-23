import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'

const require = createRequire(import.meta.url)
const { JSDOM } = require(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const { window } = new JSDOM('<main></main>')
for (const key of ['window', 'document', 'Node', 'Element', 'SVGElement', 'HTMLElement']) {
  Object.defineProperty(globalThis, key, { configurable: true, value: window[key] })
}
const { createApp, computed, reactive, h, nextTick, ref } = require('vue')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const { editAction, deleteAction } = require('../row-actions.ts')

function mountMenu(t, list, onClick, auth) {
  const permissions = reactive(new Set())
  const touch = ref(false)
  const url = new URL('../index.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(url, 'utf8'), { filename: url.pathname })
  const source = compileScript(descriptor, { id: 'more', inlineTemplate: true }).content
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const mocks = {
    '@/hooks/core/useAuth': { useAuth: () => ({ hasAuth: (key) => permissions.has(key) }) },
    '@vueuse/core': { useMediaQuery: () => touch },
    'vue-i18n': { useI18n: () => ({ locale: ref('en'), te: () => true, t: (key) => key }) }
  }
  const exports = {}
  compileFunction(outputText, ['require', 'exports', 'computed'])(
    (key) => mocks[key] ?? require(key),
    exports,
    computed
  )
  const app = createApp(exports.default, { list, onClick, auth })
  app.component('ElDropdown', ({ trigger }, { slots }) =>
    h('section', { 'data-trigger': trigger }, [slots.default(), slots.dropdown()])
  )
  app.component('ElDropdownMenu', (_, { slots }) => h('menu', slots.default()))
  app.component('ElDropdownItem', (props, { slots }) => h('button', props, slots.default()))
  app.component('FreesiaIconButton', () => h('button'))
  app.component('FreesiaSvgIcon', () => h('svg'))
  app.mount('main')
  t.after(() => app.unmount())
  return { permissions, touch }
}

test('permission changes hide empty menus and keep a single permitted action under More', async (t) => {
  const selected = []
  const { permissions, touch } = mountMenu(
    t,
    [
      { ...editAction, auth: 'update', onSelect: () => selected.push('row 2') },
      { ...deleteAction, auth: 'delete', onSelect: assert.fail }
    ],
    assert.fail
  )
  assert.equal(document.querySelector('button'), null)
  permissions.add('update')
  await nextTick()
  assert.equal(document.querySelector('section').dataset.trigger, 'hover')
  assert.equal(document.querySelectorAll('menu button').length, 1)
  assert.equal(document.querySelector('menu').textContent, editAction.label)
  document.querySelector('menu button').click()
  assert.deepEqual(selected, ['row 2'])
  touch.value = true
  await nextTick()
  assert.equal(document.querySelector('section').dataset.trigger, 'click')
  permissions.clear()
  await nextTick()
  assert.equal(document.querySelector('button'), null)
})

test('role-style items without a callback still emit their selection exactly once', (t) => {
  const selected = []
  mountMenu(t, [editAction], (item) => selected.push(item.key))
  document.querySelector('menu button').click()
  assert.deepEqual(selected, ['edit'])
})

test('the group permission and each action must still be granted at click time', async (t) => {
  const { permissions } = mountMenu(
    t,
    [{ ...editAction, auth: 'update', onSelect: assert.fail }],
    assert.fail,
    'query'
  )
  permissions.add('update')
  await nextTick()
  assert.equal(document.querySelector('menu'), null)
  permissions.add('query')
  await nextTick()
  const action = document.querySelector('menu button')
  assert.ok(action)
  permissions.delete('update')
  action.click()
  await nextTick()
  assert.equal(document.querySelector('menu'), null)
})
