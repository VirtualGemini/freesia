import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
const win = installComponentDom({
  visual: true,
  globals: [
    'HTMLInputElement',
    'Event',
    'MouseEvent',
    'FocusEvent',
    'MutationObserver',
    'getComputedStyle',
    'requestAnimationFrame',
    'cancelAnimationFrame'
  ]
})
const vue = require('vue')
const { createApp, h, nextTick, reactive } = vue
const element = require('element-plus')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')
const api = {}
const messages = []
const external = {
  '@/hooks/core/useOverlayRules': require('../../../../hooks/core/useOverlayRules.ts'),
  '@/hooks/core/useFormSubmission': require('../../../../hooks/core/useFormSubmission.ts'),
  '@/api/mail': api,
  '@/hooks/core/useAuth': { useAuth: () => ({ hasAuth: () => true }) },
  '@/hooks/core/useFormDialogLayout': require('../../../../hooks/core/useFormDialogLayout.ts'),
  'vue-i18n': { useI18n: () => ({ t: (key) => key }) },
  'element-plus': { ...element, ElMessage: { success: (s) => messages.push(s) } }
}
function loadComponent(path) {
  const url = new URL(path, import.meta.url)
  // Match the existing build's Vue auto imports, without starting Vite or writing generated files.
  const source = readFileSync(url, 'utf8')
  const auto = ['computed', 'ref', 'reactive', 'watch', 'onBeforeUnmount']
  const descriptor = parse(source, { filename: url.pathname }).descriptor
  const script = compileScript(descriptor, { id: url.pathname, inlineTemplate: true }).content
  const output = ts.transpileModule(script, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true
    }
  }).outputText
  const exports = {}
  compileFunction(output, ['require', 'exports', ...auto], { filename: url.pathname })(
    (key) => (key in external ? external[key] : createRequire(url)(key)),
    exports,
    ...auto.map((name) => vue[name])
  )
  return exports
}
const overflow = '@/components/core/base/freesia-overflow-tooltip/index.vue'
const help = '@/components/core/forms/freesia-label-tooltip/index.vue'
external[overflow] = loadComponent(
  '../../../../components/core/base/freesia-overflow-tooltip/index.vue'
)
external[help] = loadComponent('../../../../components/core/forms/freesia-label-tooltip/index.vue')
const Form = loadComponent('../components/MailAccountFormDialog.vue').default
const flush = async () => {
  await new Promise((resolve) => setTimeout(resolve, 0))
  await nextTick()
}
const detail = {
  id: 'account-id',
  name: 'Sender',
  groupId: 'group-id',
  username: 'login',
  passwordSet: true,
  fromAddress: 'sender@example.invalid',
  fromName: '',
  replyTo: null,
  host: 'smtp.example.invalid',
  port: 465,
  sslEnabled: 1,
  starttls: 0,
  priority: 100,
  enabled: 1,
  remark: ''
}
function registerFormComponents(app) {
  for (const name of [
    'ElIcon',
    'ElTooltip',
    'ElButton',
    'ElForm',
    'ElFormItem',
    'ElRow',
    'ElCol',
    'ElSelect',
    'ElOption',
    'ElSwitch',
    'ElInput',
    'ElInputNumber'
  ])
    app.component(name, element[name])
  app.component('ElDialog', {
    props: ['modelValue'],
    setup:
      (props, { slots }) =>
      () =>
        props.modelValue ? h('div', [slots.default?.(), slots.footer?.()]) : null
  })
  app.config.warnHandler = () => {}
}

async function mount(mode = 'edit') {
  const state = reactive({
    visible: false,
    dialogMode: mode,
    detail: mode === 'edit' ? detail : undefined,
    groupOptions: [{ id: 'group-id', name: 'Group', active: 1 }],
    providers: []
  })
  const root = document.createElement('div')
  document.body.append(root)
  const app = createApp({
    setup: () => () => h(Form, { ...state, 'onUpdate:visible': (value) => (state.visible = value) })
  })
  registerFormComponents(app)
  app.mount(root)
  state.visible = true
  await flush()
  return {
    root,
    state,
    close() {
      app.unmount()
      root.remove()
    }
  }
}
async function input(node, value) {
  assert.ok(node)
  node.value = value
  node.dispatchEvent(new win.Event('input', { bubbles: true }))
  node.dispatchEvent(new win.Event('change', { bubbles: true }))
  node.dispatchEvent(new win.FocusEvent('blur'))
  await flush()
}
function button(root, key) {
  const node = [...root.querySelectorAll('button')].find((b) => b.textContent.trim() === key)
  assert.ok(node, key)
  node.click()
  return node
}

test('reflowing the sender form preserves the active draft across the 640px boundary', async () => {
  const form = await mount()
  const originalWidth = win.innerWidth
  try {
    const field = form.root.querySelector('input')
    await input(field, 'Unsaved name')
    for (const [width, span] of [
      [641, 12],
      [640, 24],
      [375, 24],
      [1100, 12]
    ]) {
      win.innerWidth = width
      win.dispatchEvent(new win.Event('resize'))
      await flush()
      assert.ok(field.closest('.el-col-' + span))
      assert.equal(form.root.querySelector('input').value, 'Unsaved name')
    }
  } finally {
    form.close()
    win.innerWidth = originalWidth
  }
})

test('help icons use the overflow bubble even when the label fits', async () => {
  const form = await mount()
  try {
    const icon = form.root.querySelector('.cursor-help')
    assert.ok(icon)
    icon.dispatchEvent(new win.MouseEvent('mouseenter'))
    const { popperClass, showAfter, hideAfter } = external[overflow].overflowTooltipOptions
    await new Promise((resolve) => setTimeout(resolve, showAfter + 80))
    const bubble = document.querySelector(`.${popperClass}`)
    assert.ok(bubble)
    assert.equal(bubble.textContent, 'pages.config.mailAccount.form.tooltips.group')
    assert.equal(bubble.querySelector('.el-popper__arrow'), null)

    // Allow time to cross the gap, then keep the bubble open while reading it.
    icon.dispatchEvent(new win.MouseEvent('mouseleave'))
    await new Promise((resolve) => setTimeout(resolve, 200))
    assert.equal(bubble.getAttribute('aria-hidden'), 'false')
    bubble.dispatchEvent(new win.MouseEvent('mouseenter'))
    await new Promise((resolve) => setTimeout(resolve, hideAfter + 50))
    assert.equal(bubble.getAttribute('aria-hidden'), 'false')
  } finally {
    form.close()
  }
})

test('priority rejects out-of-range and fractional input without clipping it or sending a request', async () => {
  const calls = []
  api.fetchMailAccountUpdate = async (data) => calls.push(data)
  const form = await mount()
  try {
    const priority = form.root.querySelectorAll('input[role="spinbutton"]')[1]
    for (const value of ['-1', '10000', '1.5']) {
      await input(priority, value)
      const submit = button(form.root, 'table.form.submit')
      await nextTick()
      // Wait for Element Plus's delayed feedback instead of racing its transition timer.
      const deadline = Date.now() + 1500
      while (
        (submit.disabled || !form.root.querySelector('.el-form-item__error')) &&
        Date.now() < deadline
      ) {
        await new Promise((resolve) => setTimeout(resolve, 20))
        await nextTick()
      }
      assert.equal(submit.disabled, false)
      assert.equal(priority.value, value)
      assert.match(form.root.textContent, /mail\.account\.priorityHint/)
      assert.equal(calls.length, 0)
    }
    await input(priority, '9999')
    button(form.root, 'table.form.submit')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(calls[0].priority, 9999)
    assert.equal(Object.hasOwn(calls[0], 'password'), false)
  } finally {
    form.close()
  }
})

test('saving locks the form without repainting its inputs as disabled and unlocks on failure', async () => {
  const request = Promise.withResolvers()
  let calls = 0
  api.fetchMailAccountUpdate = () => {
    calls++
    return request.promise
  }
  const form = await mount()
  try {
    const field = form.root.querySelector('input[type="password"]')
    const submit = button(form.root, 'table.form.submit')
    await flush()
    assert.equal(submit.disabled, true)
    assert.equal(field.disabled, false)
    assert.ok(field.closest('form[inert][aria-busy="true"]'))
    submit.click()
    request.reject(Error('unavailable'))
    await flush()
    assert.equal(calls, 1)
    assert.equal(submit.disabled, false)
    assert.equal(field.closest('[inert]'), null)
    assert.equal(form.root.querySelector('input[type="password"]'), field)
  } finally {
    form.close()
  }
})

test('failed save retains the exact password and input node; close and success clear it without storing it', async () => {
  win.localStorage.clear()
  win.sessionStorage.clear()
  const calls = []
  api.fetchMailAccountUpdate = async (data) => {
    calls.push(data)
    throw Error('unavailable')
  }
  const form = await mount()
  try {
    const password = form.root.querySelector('input[type="password"]')
    const original = '  test-only value  '
    await input(password, original)
    button(form.root, 'table.form.submit')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(calls[0].password, original)
    assert.equal(form.root.querySelector('input[type="password"]'), password)
    assert.equal(password.value, original)
    assert.equal(win.sessionStorage.length, 0)
    assert.equal(win.localStorage.length, 0)
    button(form.root, 'common.cancel')
    await flush()
    form.state.visible = true
    await flush()
    assert.equal(form.root.querySelector('input[type="password"]').value, '')
    api.fetchMailAccountUpdate = async (data) => calls.push(data)
    await input(form.root.querySelector('input[type="password"]'), original)
    button(form.root, 'table.form.submit')
    await flush()
    assert.equal(form.state.visible, false)
    form.state.visible = true
    await flush()
    assert.equal(form.root.querySelector('input[type="password"]').value, '')
    assert.equal(win.sessionStorage.length, 0)
    assert.equal(win.localStorage.length, 0)
  } finally {
    form.close()
  }
})

test('late sender writes cannot close or unlock the next form', async () => {
  const writes = []
  api.fetchMailAccountUpdate = () => {
    const job = Promise.withResolvers()
    writes.push(job)
    return job.promise
  }
  const form = await mount()
  try {
    button(form.root, 'table.form.submit')
    await flush()
    form.state.visible = false
    await flush()
    form.state.visible = true
    await flush()
    const save = button(form.root, 'table.form.submit')
    await flush()
    assert.equal(writes.length, 2)
    writes[0].resolve()
    await flush()
    assert.ok(form.state.visible)
    assert.ok(save.disabled)
    writes[1].resolve()
    await flush()
    assert.equal(form.state.visible, false)
  } finally {
    form.close()
  }
})

test('editing opens with the current detail when a real parent patches detail and visibility in the same tick', async () => {
  const calls = []
  api.fetchMailAccountUpdate = async (data) => calls.push(data)
  api.fetchMailAccountCreate = async () => assert.fail('an edit must not create an account')
  const current = {
    ...detail,
    name: 'Selected sender',
    groupId: 'selected-group',
    fromName: 'Selected display',
    replyTo: 'reply@example.invalid',
    priority: 321,
    remark: 'Selected remark'
  }
  const parent = `
    <template>
      <button data-open-edit @click="openEdit">Edit</button>
      <MailAccountFormDialog
        v-model:visible="visible"
        :dialog-mode="mode"
        :detail="selected"
        :group-options="groups"
        :providers="[]"
      />
    </template>
    <script setup lang="ts">
      import { ref } from 'vue'
      import MailAccountFormDialog from 'test-account-form'
      import { current } from 'test-account-detail'
      const visible = ref(false)
      const mode = ref('create')
      const selected = ref()
      const groups = [
        { id: 'first-group', name: 'First group', active: 1 },
        { id: 'selected-group', name: 'Selected group', active: 1 }
      ]
      function openEdit() {
        mode.value = 'edit'
        selected.value = current
        visible.value = true
      }
    </script>
  `
  const filename = new URL('./SameTickAccountParent.vue', import.meta.url).pathname
  const script = compileScript(parse(parent, { filename }).descriptor, {
    id: 'same-tick-account-parent',
    inlineTemplate: true
  }).content
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true
    }
  })
  const compiled = {}
  compileFunction(outputText, ['require', 'exports'], { filename })(
    (key) =>
      key === 'test-account-form'
        ? { default: Form, __esModule: true }
        : key === 'test-account-detail'
          ? { current }
          : require(key),
    compiled
  )
  const root = document.createElement('div')
  document.body.append(root)
  const app = createApp(compiled.default)
  registerFormComponents(app)
  app.mount(root)
  try {
    assert.equal(root.querySelector('.mail-account-form'), null)
    root.querySelector('[data-open-edit]').click()
    await flush()
    const field = (placeholder) => root.querySelector(`input[placeholder="${placeholder}"]`)
    assert.equal(field('pages.config.mailAccount.form.placeholders.name').value, 'Selected sender')
    assert.equal(field('pages.config.mailAccount.form.placeholders.username').value, 'login')
    assert.equal(field('mail.account.fromHint').value, 'sender@example.invalid')
    assert.equal(
      field('pages.config.mailAccount.form.placeholders.fromName').value,
      'Selected display'
    )
    assert.equal(field('mail.account.hostPlaceholder').value, 'smtp.example.invalid')
    assert.equal(root.querySelectorAll('input[role="spinbutton"]')[0].value, '465')
    assert.equal(root.querySelectorAll('input[role="spinbutton"]')[1].value, '321')
    assert.match(root.querySelector('.el-select').textContent, /Selected group/)
    assert.equal(root.querySelector('input[type="password"]').value, '')
    assert.equal(root.querySelector('.el-form-item__error'), null)
    assert.equal(calls.length, 0)
    button(root, 'table.form.submit')
    await flush()
    assert.equal(calls.length, 1)
    assert.deepEqual(calls[0], {
      id: 'account-id',
      name: 'Selected sender',
      groupId: 'selected-group',
      username: 'login',
      fromAddress: 'sender@example.invalid',
      fromName: 'Selected display',
      replyTo: 'reply@example.invalid',
      host: 'smtp.example.invalid',
      port: 465,
      sslEnabled: 1,
      starttls: 0,
      priority: 321,
      remark: 'Selected remark'
    })
  } finally {
    app.unmount()
    root.remove()
  }
})

test('only changed login settings require a new password; restoring the settings retains the stored one', async () => {
  const calls = []
  api.fetchMailAccountUpdate = async (data) => calls.push(data)
  const form = await mount()
  try {
    const field = (placeholder) => form.root.querySelector(`input[placeholder="${placeholder}"]`)
    const host = field('mail.account.hostPlaceholder')
    const password = form.root.querySelector('input[type=password]')
    await input(host, 'other.example.invalid')
    button(form.root, 'table.form.submit')
    await flush()
    await new Promise((resolve) => setTimeout(resolve, 120))
    assert.match(form.root.textContent, /mail\.account\.loginChanged/)
    assert.equal(calls.length, 0)
    assert.equal(password.value, '')
    await input(host, ' SMTP.EXAMPLE.INVALID ')
    await input(field('mail.account.fromHint'), 'another@example.invalid')
    button(form.root, 'table.form.submit')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(Object.hasOwn(calls[0], 'password'), false)
  } finally {
    form.close()
  }
})
