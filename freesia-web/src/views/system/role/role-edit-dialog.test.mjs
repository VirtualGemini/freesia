import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../tests/component-dom.mjs'

installComponentDom()
const require = createRequire(import.meta.url)
const vue = require('vue')
const { createApp, h, nextTick, ref } = vue
const { compileScript, parse } = require('@vue/compiler-sfc')
const ts = require('typescript')
function loadDialog() {
  const source = readFileSync(new URL('./modules/role-edit-dialog.vue', import.meta.url), 'utf8')
  const script = compileScript(parse(source).descriptor, { id: 'role', inlineTemplate: true })
  const { outputText } = ts.transpileModule(script.content, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 }
  })
  const imports = {
    vue,
    '@/hooks/core/useOverlayRules': require('../../../hooks/core/useOverlayRules.ts'),
    '@/hooks/core/useFormSubmission': require('../../../hooks/core/useFormSubmission.ts'),
    '@/hooks/core/useAuth': { useAuth: () => ({ hasAuth: () => true }) },
    '@/utils/sys/logger': { logger: { debug: assert.fail } },
    'vue-i18n': { useI18n: () => ({ t: (key) => key }) }
  }
  const exports = {}
  const auto = ['ref', 'computed', 'reactive', 'watch']
  compileFunction(outputText, ['require', 'exports', ...auto])(
    (key) => imports[key],
    exports,
    ...auto.map((key) => vue[key])
  )
  return exports.default
}

test('role validation cannot submit twice or escape into a reopened dialog', async (t) => {
  const Role = loadDialog()
  const visible = ref(false)
  const row = ref()
  const validations = []
  const writes = []
  const root = document.createElement('main')
  const app = createApp(() =>
    h(Role, {
      modelValue: visible.value,
      saving: false,
      dialogType: 'edit',
      roleData: row.value,
      onSubmit: (value) => writes.push(value.roleName)
    })
  )
  let closed
  app.component('ElDialog', (props, { slots }) => {
    closed = props.onClosed
    return h('section', [slots.default(), slots.footer()])
  })
  app.component('ElForm', {
    props: ['model'],
    setup(props, { expose }) {
      expose({
        validate() {
          const job = Promise.withResolvers()
          validations.push(job)
          return job.promise
        },
        clearValidate() {}
      })
      return () => h('p', props.model.roleName)
    }
  })
  app.component('ElButton', (props) =>
    h('button', { onClick: props.onClick, disabled: props.disabled })
  )
  for (const name of ['ElFormItem', 'ElInput', 'ElSwitch']) app.component(name, () => null)
  app.mount(root)
  t.after(() => app.unmount())
  const open = async (roleName) => {
    row.value = { roleName, roleCode: 'test', description: 'role', enabled: true }
    visible.value = true
    await nextTick()
  }
  await open('First')
  const save = root.querySelector('button:last-child')
  save.click()
  save.click()
  await nextTick()
  assert.equal(validations.length, 1)
  assert.ok(save.disabled)
  visible.value = false
  await nextTick()
  assert.equal(root.querySelector('p').textContent, 'First')
  await open('Next')
  closed()
  await nextTick()
  assert.equal(root.querySelector('p').textContent, 'Next')
  save.click()
  validations[0].resolve(true)
  await new Promise((resolve) => setImmediate(resolve))
  assert.deepEqual(writes, [])
  assert.ok(save.disabled)
  validations[1].resolve(true)
  await new Promise((resolve) => setImmediate(resolve))
  assert.deepEqual(writes, ['Next'])
  visible.value = false
  await nextTick()
  closed()
  await nextTick()
  assert.equal(root.querySelector('p').textContent, '')
})
