import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
installComponentDom({ html: '<main></main>' })
const { createApp, computed, reactive, h, nextTick, ref } = require('vue')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const { editAction, deleteAction } = require('../row-actions.ts')

function load(source, mocks) {
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const exports = {}
  compileFunction(outputText, ['require', 'exports', 'computed'])(
    (key) => mocks[key] ?? require(key),
    exports,
    computed
  )
  return exports
}

function mountMenu(t, list, onClick, auth) {
  const permissions = reactive(new Set())
  const touch = ref(false)
  const url = new URL('../index.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(url, 'utf8'), { filename: url.pathname })
  const source = compileScript(descriptor, { id: 'more', inlineTemplate: true }).content
  const mocks = {
    '@/hooks/core/useAuth': { useAuth: () => ({ hasAuth: (key) => permissions.has(key) }) },
    '@vueuse/core': { useMediaQuery: () => touch },
    'vue-i18n': { useI18n: () => ({ locale: ref('en'), te: () => true, t: (key) => key }) }
  }
  const exports = load(source, mocks)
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

test('items without a callback still emit their selection exactly once', (t) => {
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

const More = () => null
const { operationColumn } = load(
  readFileSync(new URL('../operation-column.ts', import.meta.url), 'utf8'),
  {
    './index.vue': { default: More }
  }
)

test('operation visibility follows permissions in the table and picker without losing user choices', () => {
  const { useTableColumns } = load(
    readFileSync(new URL('../../../../../hooks/core/useTableColumns.ts', import.meta.url), 'utf8'),
    { '@/locales': { default: { global: { locale: 'en' } } } }
  )
  const allowed = ref(false)
  const pinned = ref(true)
  const { columns, columnChecks, toggleColumn } = useTableColumns(() => [
    { prop: 'name' },
    operationColumn('actions', () => [editAction], {
      available: () => allowed.value,
      pinRight: () => pinned.value
    })
  ])
  const props = (source) => source.value.map((col) => col.prop)
  assert.deepEqual(props(columns), ['name'])
  assert.deepEqual(props(columnChecks), ['name'])
  allowed.value = true
  assert.deepEqual(props(columns), ['name', 'operation'])
  assert.equal(columns.value[1].fixed, 'right')
  pinned.value = false
  assert.equal(columns.value[1].fixed, false)
  toggleColumn('operation', false)
  allowed.value = false
  assert.deepEqual(props(columnChecks), ['name'])
  allowed.value = true
  assert.deepEqual(props(columnChecks), ['name', 'operation'])
  assert.deepEqual(props(columns), ['name'])
})

test('the default operation column renders More with fresh actions for each row', () => {
  const selected = []
  const column = operationColumn('list.operation', (row) =>
    row.builtin ? [] : [{ ...editAction, onSelect: () => selected.push(row.id) }]
  )
  assert.equal(column.label, 'list.operation')
  assert.equal(column.width, 120)
  assert.equal(column.fixed, 'right')
  const first = column.formatter({ id: 1 })
  const second = column.formatter({ id: 2 })
  assert.equal(first.type, More)
  assert.deepEqual(column.formatter({ builtin: true }).props.list, [])
  second.props.list[0].onSelect()
  first.props.list[0].onSelect()
  assert.deepEqual(selected, [2, 1])
})
