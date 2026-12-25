import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { installComponentDom } from '../../../tests/component-dom.mjs'

const win = installComponentDom({
  visual: true,
  globals: [
    'HTMLInputElement',
    'FocusEvent',
    'getComputedStyle',
    'requestAnimationFrame',
    'cancelAnimationFrame'
  ]
})
const require = createRequire(import.meta.url)
const { createApp, h, nextTick, ref } = require('vue')
const { ElForm, ElFormItem, ElInput } = require('element-plus')
const { useOverlayRules } = require('./useOverlayRules.ts')

test('focus restoration before the closing render does not start a new blur validation', async (t) => {
  const visible = ref(true)
  const form = ref()
  const root = document.createElement('main')
  const errors = []
  const app = createApp({
    setup() {
      const rules = useOverlayRules(() => visible.value, {
        name: [{ required: true, trigger: 'blur', message: 'Required' }]
      })
      return () =>
        h(
          ElForm,
          {
            ref: form,
            model: { name: '' },
            rules: rules.value,
            validateOnRuleChange: false,
            onValidate: (key, valid) => errors.push([key, valid])
          },
          () => h(ElFormItem, { prop: 'name' }, () => h(ElInput, { modelValue: '' }))
        )
    }
  })
  app.mount(root)
  t.after(() => app.unmount())
  const blur = async () => {
    root.querySelector('input').dispatchEvent(new win.FocusEvent('blur'))
    await new Promise((resolve) => setImmediate(resolve))
  }
  visible.value = false
  await blur()
  assert.deepEqual(errors, [])
  assert.ok(root.querySelector('.is-required'))
  assert.equal(root.querySelector('.is-error'), null)

  visible.value = true
  await nextTick()
  await blur()
  assert.deepEqual(errors, [['name', false]])
  visible.value = false
  await blur()
  assert.ok(root.querySelector('.is-error'))
  assert.equal(errors.length, 1)
  await assert.rejects(form.value.validate())
})
