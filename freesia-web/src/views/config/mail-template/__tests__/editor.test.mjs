import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../../tests/component-dom.mjs'

// Mount the actual, locally compiled SFCs; no Vite server, browser, or shared build output.
const require = createRequire(import.meta.url)
const win = installComponentDom({
  html: '<main></main>',
  visual: true,
  globals: [
    'DOMParser',
    'MutationObserver',
    'sessionStorage',
    'getComputedStyle',
    'requestAnimationFrame',
    'cancelAnimationFrame'
  ]
})
const { computed, createApp, h, nextTick, onBeforeUnmount, reactive, ref } = require('vue')
const { parse, compileScript, compileStyle } = require('@vue/compiler-sfc')
const ts = require('typescript')
const { tabDrafts } = require('../drafts.ts')
const stubs = {}
const buttons = (name, tag) => ({
  name,
  inheritAttrs: false,
  setup(_, { attrs, slots }) {
    return () =>
      h(tag, { ...attrs }, [
        slots.header?.({}),
        slots.default?.(),
        slots.left?.(),
        slots.footer?.()
      ])
  }
})
const button = buttons('ElButton', 'button'),
  box = buttons('Box', 'div')
const messages = []
const identity = reactive({ account: 'test', session: 'tab', pending: false })
const owner = () => ({ ...identity })
const mockApi = {}
const external = {
  '@/config/product': { brandText: () => 'Mail' },
  '@/hooks/core/useOverlayRules': require('../../../../hooks/core/useOverlayRules.ts'),
  '@/hooks/core/useFormSubmission': require('../../../../hooks/core/useFormSubmission.ts'),
  '@/utils/sys/logger': { logger: { error() {} } },
  'vue-i18n': { useI18n: () => ({ t: (k) => k }) },
  'element-plus': {
    ...require('element-plus'),
    ElMessage: { success: (s) => messages.push(s), error: (s) => messages.push(s) }
  },
  '@/api/mailTemplate': mockApi,
  '@/store/modules/user': {
    useAccountStore: () => ({
      get activeUserId() {
        return identity.account
      }
    })
  },
  '@/utils/http/browser-session': {
    browserSessionId: computed(() => (identity.pending ? '' : identity.session)),
    isSessionLoggingOut: computed(() => identity.pending)
  },
  '../use-tab-drafts': {
    useTabDrafts: () => {
      const store = tabDrafts(sessionStorage, owner)
      onBeforeUnmount(store.close)
      return store
    }
  },
  './use-tab-drafts': {
    useTabDrafts: () => {
      const store = tabDrafts(sessionStorage, owner)
      onBeforeUnmount(store.close)
      return store
    }
  },
  '@/hooks/core/useSearchBarVisibility': { useSearchBarVisibility: () => ref(false) },
  '@/hooks/core/useAuth': {
    useAuth: () => ({
      hasAuth: (key) =>
        key === 'system:mail-template:create' ||
        (['editor-owner', 'metadata-owner'].includes(identity.account) &&
          key === 'system:mail-template:query') ||
        (identity.account === 'metadata-owner' &&
          ['system:mail-template:update', 'system:mail-template:enable'].includes(key)) ||
        (identity.account === 'editor-owner' && key === 'system:mail-template:editor')
    })
  },
  'vue-router': {
    useRoute: () => ({ query: {}, meta: {} }),
    useRouter: () => ({ replace: () => {} })
  },
  '@/utils/http/error': { HttpError: class extends Error {} },
  '@/hooks/core/useTable': {
    useTable: ({ core }) => {
      if (
        !['editor-owner', 'metadata-owner'].includes(identity.account) &&
        core.immediate !== false
      )
        throw Error('create-only issued a list query')
      return {
        data: ref([]),
        pagination: {},
        columns: core.columnsFactory(),
        columnChecks: ref([]),
        clearData: () => {},
        cancelRequest: () => {},
        refreshData: () => {
          throw Error('unexpected query')
        }
      }
    }
  },
  '@vueuse/core': {
    useElementSize: () => ({ width: ref(660) }),
    useResizeObserver: () => {}
  },
  '@/hooks/core/useViewportSize': {
    useViewportSize: () => ({ width: ref(1100) })
  }
}
function load(file) {
  const url = new URL(file, import.meta.url),
    r = createRequire(url)
  const text = readFileSync(url, 'utf8')
  const code = file.endsWith('.vue')
    ? compileScript(parse(text, { filename: url.pathname }).descriptor, {
        id: 'test-mail-template',
        inlineTemplate: true
      }).content
    : text
  const { outputText } = ts.transpileModule(code, {
    compilerOptions: {
      target: ts.ScriptTarget.ES2022,
      module: ts.ModuleKind.CommonJS,
      esModuleInterop: true
    }
  })
  const exports = {}
  compileFunction(outputText, ['require', 'exports'], { filename: url.pathname })(
    (k) => (k in external ? external[k] : k in stubs ? stubs[k] : k.endsWith('.vue') ? box : r(k)),
    exports
  )
  return exports
}
const metadata = {
  sendTypes: ['EMAIL_CHANGED_NOTICE'],
  languages: ['zh', 'en'],
  templateTypes: ['CUSTOM', 'SYSTEM'],
  variables: ['username', 'appName'],
  previewSample: { username: 'Guest', appName: 'Mail', code: '001234', validityMinutes: 7 }
}
stubs['@/components/core/forms/freesia-button-more/operation-column'] = load(
  '../../../../components/core/forms/freesia-button-more/operation-column.ts'
)
stubs['../metadata'] = stubs['./metadata'] = load('../metadata.ts')
external['../use-tab-drafts'] = external['./use-tab-drafts'] = load('../use-tab-drafts.ts')
stubs['@/components/core/base/freesia-spring-highlight/index.vue'] = load(
  '../../../../components/core/base/freesia-spring-highlight/index.vue'
)
stubs['./MailLayerName.vue'] = load('../components/MailLayerName.vue')
stubs['@/components/core/base/ViewportSwitch.vue'] = load(
  '../../../../components/core/base/ViewportSwitch.vue'
)
stubs['./MailPreviewDialog.vue'] = load('../components/MailPreviewDialog.vue')
stubs['./MailBlockProperties.vue'] = load('../components/MailBlockProperties.vue')
stubs['./MailCanvasBlock.vue'] = load('../components/MailCanvasBlock.vue')
const Editor = load('../components/MailEditor.vue').default
stubs['./components/MailEditor.vue'] = Editor
const Page = load('../MailTemplatePage.vue').default
stubs['./MailTemplatePage.vue'] = Page
const RoutePage = load('../index.vue').default
const flush = async () => {
  await new Promise((ok) => setTimeout(ok, 0))
  await nextTick()
}
const mount = (component, props, components = {}) => {
  const root = document.createElement('div')
  document.body.append(root)
  const app = createApp(component, props)
  app.config.warnHandler = () => {}
  for (const name of [
    'ElButton',
    'ElForm',
    'ElFormItem',
    'ElSelect',
    'ElOption',
    'ElSpace',
    'ElCard',
    'ElRow',
    'ElCol',
    'ElSwitch',
    'ElInput',
    'ElDialog',
    'FreesiaSearchBar',
    'FreesiaTableHeader',
    'FreesiaTable'
  ])
    app.component(name, components[name] || (name === 'ElButton' ? button : box))
  app.directive('ripple', {})
  app.directive('stable-loading', {})
  app.mount(root)
  return {
    root,
    close() {
      app.unmount()
      root.remove()
    }
  }
}
const click = (root, key) => {
  const el = [...root.querySelectorAll('button')].find((b) => b.textContent.trim().endsWith(key))
  assert.ok(el, key)
  el.click()
}

test('the template editor styles leave the route transition unchanged', async () => {
  mockApi.fetchMailTemplateMetadata = async () => metadata
  const url = new URL('../MailTemplatePage.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(url, 'utf8'), { filename: url.pathname })
  const scope = 'data-v-test-mail-template'
  const globalStyle = document.createElement('style')
  const transitions = new URL(
    '../../../../assets/styles/core/router-transition.scss',
    import.meta.url
  )
  globalStyle.textContent = require('sass').compile(transitions.pathname).css
  const style = document.createElement('style')
  const compiled = compileStyle({
    filename: url.pathname,
    source: descriptor.styles[0].content,
    scoped: true,
    id: scope,
    preprocessLang: 'scss'
  })
  assert.deepEqual(compiled.errors, [])
  style.textContent = compiled.code
  const page = mount(RoutePage, {
    [scope]: '',
    class: 'slide-left-enter-active slide-left-enter-from'
  })
  try {
    await flush()
    document.head.append(globalStyle)
    const view = page.root.querySelector('.mail-template-page')
    const original = win.getComputedStyle(view).transform
    assert.ok(original)
    document.head.append(style)
    assert.equal(win.getComputedStyle(view).transform, original)
  } finally {
    globalStyle.remove()
    style.remove()
    page.close()
  }
})

test('create-only opens from the matching built-in with no list or direct-id request', async () => {
  const calls = []
  mockApi.fetchMailTemplateMetadata = async () => metadata
  mockApi.fetchBuiltinTemplate = async (p, l) => {
    calls.push([p, l])
    return {
      templateType: 'SYSTEM',
      language: l,
      sendType: p,
      subject: 'Builtin',
      content: '<p>notice</p>'
    }
  }
  const page = mount(Page, {})
  try {
    await flush()
    click(page.root, 'mailTemplate.actions.add')
    await flush()
    assert.deepEqual(calls, [['EMAIL_CHANGED_NOTICE', 'zh']])
    assert.doesNotMatch(page.root.textContent, /actions\.editMail/)
    assert.equal(page.root.querySelector('div.mail-template-form') !== null, true)
  } finally {
    page.close()
  }
})

test('status switches are read-only even with enable permission and built-ins stay on', async () => {
  mockApi.fetchMailTemplateMetadata = async () => metadata
  identity.account = 'metadata-owner'
  let status
  const page = mount(
    Page,
    {},
    {
      FreesiaTable: {
        props: ['columns'],
        setup(props) {
          status = props.columns.find((col) => col.prop === 'enabled').formatter
          return () => h('div')
        }
      }
    }
  )
  try {
    await flush()
    for (const templateType of ['SYSTEM', 'CUSTOM']) {
      for (const enabled of [0, 1]) {
        const toggle = status({ templateType, enabled })
        assert.equal(toggle.type, external['element-plus'].ElSwitch)
        assert.equal(toggle.props.modelValue, templateType === 'SYSTEM' || enabled === 1)
        assert.equal(toggle.props.disabled, true)
        assert.equal(toggle.props['onUpdate:modelValue'], undefined)
      }
    }
  } finally {
    page.close()
    identity.account = 'test'
  }
})

test('only the editor permission opens View Template; built-ins are read-only and preview stays separate', async () => {
  mockApi.fetchMailTemplateMetadata = async () => metadata
  for (const templateType of ['CUSTOM', 'SYSTEM']) {
    for (const account of ['metadata-owner', 'editor-owner']) {
      sessionStorage.clear()
      identity.account = account
      const row = {
        id: 'example',
        templateType,
        name: 'Example',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        subject: 'Notice'
      }
      let loads = 0
      mockApi.fetchMailTemplateGet = async () => {
        loads++
        return { ...row, content: '<p>Original</p>' }
      }
      if (account === 'metadata-owner')
        tabDrafts(sessionStorage, owner).write('session', 'editor', row.id)
      let actions
      const page = mount(
        Page,
        {},
        {
          FreesiaTable: {
            props: ['columns'],
            setup(props) {
              return () => {
                const column = props.columns.find((col) => col.prop === 'operation')
                actions = column.formatter(row).props.list
                return h('div')
              }
            }
          }
        }
      )
      try {
        await flush()
        const view = actions.find((item) => item.key === 'view')
        const preview = actions.find((item) => item.key === 'preview')
        assert.equal(view.auth, 'system:mail-template:editor')
        assert.equal(view.icon, 'ri:draft-line')
        assert.equal(preview.auth, 'system:mail-template:query')
        assert.equal(preview.icon, 'ri:eye-line')
        assert.equal(
          actions.some((item) => item.key === 'edit'),
          account === 'metadata-owner' && templateType === 'CUSTOM'
        )
        await view.onSelect()
        await flush()
        if (account === 'metadata-owner') {
          assert.equal(loads, 0)
          assert.equal(page.root.querySelector('.mail-editor'), null)
          continue
        }
        assert.equal(loads, 1)
        await new Promise((resolve) =>
          win.requestAnimationFrame(() => win.requestAnimationFrame(resolve))
        )
        page.root
          .querySelector('.mail-editor-slide-left-leave-active')
          ?.dispatchEvent(new win.Event('transitionend', { bubbles: true }))
        await flush()
        assert.ok(page.root.querySelector('.mail-editor'))
        assert.equal(
          page.root.querySelector('.mail-editor__source-textarea').readOnly,
          templateType === 'SYSTEM'
        )
        assert.equal(page.root.textContent.includes('editor.save'), templateType === 'CUSTOM')
      } finally {
        page.close()
        identity.account = 'test'
      }
    }
  }
})

test('an owner or session boundary clears the mounted page editor and rejects late source results', async () => {
  for (const boundary of ['account', 'session']) {
    sessionStorage.clear()
    identity.account = 'editor-owner'
    identity.session = 'old-session'
    tabDrafts(sessionStorage, owner).write('session', 'editor', 'private-template')
    let resolveSource
    let slow = false
    mockApi.fetchMailTemplateMetadata = async () => metadata
    mockApi.fetchMailTemplateGet = async () => {
      if (slow) return new Promise((resolve) => (resolveSource = resolve))
      return {
        id: 'private-template',
        name: 'Private owner-only template',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        templateType: 'CUSTOM',
        subject: 'Private subject',
        content: '<p>Private old-account draft</p>'
      }
    }
    const page = mount(Page, {})
    try {
      await flush()
      await flush()
      await new Promise((resolve) =>
        win.requestAnimationFrame(() => win.requestAnimationFrame(resolve))
      )
      page.root
        .querySelector('.mail-editor-slide-left-leave-active')
        ?.dispatchEvent(new win.Event('transitionend', { bubbles: true }))
      await flush()
      assert.match(page.root.textContent, /Private old-account draft/)
      identity[boundary] = 'different'
      await flush()
      assert.equal(page.root.querySelector('.mail-editor'), null)
      assert.doesNotMatch(page.root.textContent, /Private old-account|Private subject/)
    } finally {
      page.close()
    }

    sessionStorage.clear()
    identity.account = 'editor-owner'
    identity.session = 'old-session'
    tabDrafts(sessionStorage, owner).write('session', 'editor', 'private-template')
    slow = true
    const pending = mount(Page, {})
    try {
      await flush()
      assert.ok(resolveSource)
      identity[boundary] = 'different'
      await flush()
      resolveSource({
        id: 'private-template',
        name: 'Late private template',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        templateType: 'CUSTOM',
        subject: 'Late private subject',
        content: '<p>Late private content</p>'
      })
      await flush()
      assert.equal(pending.root.querySelector('.mail-editor'), null)
      assert.doesNotMatch(pending.root.textContent, /Late private/)
    } finally {
      pending.close()
      identity.account = 'test'
      identity.session = 'tab'
    }
  }
})

test('the cached route remounts a clean page for a returning authorized owner without a reload', async () => {
  sessionStorage.clear()
  identity.account = 'editor-owner'
  identity.session = 'first-login'
  tabDrafts(sessionStorage, owner).write('session', 'editor', 'private-template')
  mockApi.fetchMailTemplateMetadata = async () => metadata
  mockApi.fetchMailTemplateGet = async () => ({
    id: 'private-template',
    name: 'Private owner-only template',
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'en',
    templateType: 'CUSTOM',
    subject: 'Notice',
    content: '<p>Private owner-only content</p>'
  })
  const page = mount(RoutePage, {})
  try {
    await flush()
    await new Promise((resolve) =>
      win.requestAnimationFrame(() => win.requestAnimationFrame(resolve))
    )
    page.root
      .querySelector('.mail-editor-slide-left-leave-active')
      ?.dispatchEvent(new win.Event('transitionend', { bubbles: true }))
    await flush()
    assert.match(page.root.textContent, /Private owner-only content/)
    identity.account = ''
    identity.session = ''
    await flush()
    assert.equal(page.root.querySelector('.mail-template-page'), null)
    identity.account = 'other-account'
    identity.session = 'other-login'
    await flush()
    assert.doesNotMatch(page.root.textContent, /Private owner-only/)
    assert.ok(page.root.querySelector('.mail-template-page'))
    identity.account = 'editor-owner'
    identity.session = 'new-login'
    await flush()
    assert.ok(page.root.querySelector('.mail-template-page'))
    assert.doesNotMatch(page.root.textContent, /Private owner-only/)
    click(page.root, 'mailTemplate.actions.add')
    await flush()
    assert.ok(page.root.querySelector('.mail-template-form'))
  } finally {
    page.close()
    identity.account = 'test'
    identity.session = 'tab'
  }
})

test('an unsuccessful pending logout keeps the same editor and dirty input without refetching', async () => {
  sessionStorage.clear()
  identity.account = 'editor-owner'
  identity.session = 'same-login'
  identity.pending = false
  tabDrafts(sessionStorage, owner).write('session', 'editor', 'private-template')
  let metadataCalls = 0
  let detailCalls = 0
  mockApi.fetchMailTemplateMetadata = async () => {
    metadataCalls++
    if (metadataCalls > 1) throw Error('network remains unavailable')
    return metadata
  }
  mockApi.fetchMailTemplateGet = async () => {
    detailCalls++
    if (detailCalls > 1) throw Error('network remains unavailable')
    return {
      id: 'private-template',
      name: 'Pending logout',
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      templateType: 'CUSTOM',
      subject: 'Notice',
      content: '<p>Original</p>'
    }
  }
  const page = mount(RoutePage, {})
  try {
    await flush()
    await new Promise((resolve) =>
      win.requestAnimationFrame(() => win.requestAnimationFrame(resolve))
    )
    page.root
      .querySelector('.mail-editor-slide-left-leave-active')
      ?.dispatchEvent(new win.Event('transitionend', { bubbles: true }))
    await flush()
    const editor = page.root.querySelector('.mail-editor')
    const source = page.root.querySelector('.mail-editor__source-textarea')
    assert.ok(editor)
    source.value = '<form>Unsaved input must survive</form>'
    source.dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
    identity.pending = true
    await flush()
    assert.equal(page.root.querySelector('.mail-editor'), editor)
    assert.equal(page.root.querySelector('.mail-template-page').style.display, 'none')
    identity.pending = false
    await flush()
    assert.equal(page.root.querySelector('.mail-editor'), editor)
    assert.equal(page.root.querySelector('.mail-editor__source-textarea'), source)
    assert.equal(source.value, '<form>Unsaved input must survive</form>')
    assert.equal(metadataCalls, 1)
    assert.equal(detailCalls, 1)
  } finally {
    page.close()
    identity.account = 'test'
    identity.session = 'tab'
    identity.pending = false
  }
})

test('body-only saves preserve invalid input, failed saves and edits made while saving', async () => {
  sessionStorage.clear()
  const calls = []
  let release
  mockApi.fetchMailTemplateUpdateContent = async (d) => {
    calls.push(d)
    if (calls.length === 1) throw Error('unavailable')
    if (calls.length === 2)
      return new Promise((ok) => {
        release = ok
      })
    return true
  }
  const props = {
    template: {
      id: 'saved-copy',
      sort: 1,
      remark: '',
      subject: 'Notice',
      content: '<p>Original</p>',
      name: 'Copy',
      language: 'en',
      sendType: 'EMAIL_CHANGED_NOTICE',
      templateType: 'CUSTOM',
      enabled: 0
    },
    metadata,
    readOnly: false
  }
  let editor = mount(Editor, props)
  const source = () => editor.root.querySelector('textarea.mail-editor__source-textarea')
  const edit = async (value) => {
    source().value = value
    source().dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
  }
  try {
    const before = messages.length
    await edit('<form>not a template</form>')
    click(editor.root, '.save')
    await flush()
    assert.equal(calls.length, 0)
    assert.equal(source().value, '<form>not a template</form>')
    assert.equal(messages.length, before)
    assert.equal(
      editor.root.querySelector('[role=alert]')?.textContent.trim(),
      'pages.config.mailTemplate.validation.markup'
    )
    const html =
      '<main style="width:73%"><img src="/original-img" width="71" height="28"><p>Body</p></main>'
    await edit(html)
    click(editor.root, '.save')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(source().value, html)
    editor.close()
    editor = mount(Editor, props)
    await flush()
    assert.equal(source().value, html)
    const inputNode = source()
    click(editor.root, '.save')
    await flush()
    assert.equal(calls.length, 2)
    const later = html.replace('Body', 'Later edit')
    await edit(later)
    release(true)
    await flush()
    assert.equal(source(), inputNode)
    assert.equal(source().value, later)
    click(editor.root, '.save')
    await flush()
    assert.deepEqual(calls, [
      { id: 'saved-copy', content: html },
      { id: 'saved-copy', content: html },
      { id: 'saved-copy', content: later }
    ])
  } finally {
    editor.close()
  }
})

test('restored canvas blocks never expose template resources or navigation, including forged originals', async () => {
  sessionStorage.clear()
  const { createBlock } = require('../editor-constants.ts')
  const source = '<p>Saved body</p>'
  const blocks = [
    ['image', { src: '/same-origin-image', width: '239', height: '67' }],
    ['button', { href: '/same-origin-button', content: 'Button' }],
    ['link', { href: 'https://example.invalid/destination', content: 'Link' }],
    ['markdown', { content: '![Image](/markdown-image) [Read](/markdown-target)' }],
    [
      'source',
      {
        content:
          '<p style="font-family:RemoteReference,serif"><a href="/nested-target" download target="_blank"><img src="/nested-image" width="31" height="22"></a>Nested</p>'
      }
    ],
    ['text', { content: 'Unsafe', color: 'red;background:url(/style-image)' }]
  ].map(([type, props]) => ({
    ...createBlock(type),
    props: { ...createBlock(type).props, ...props },
    original: { html: '<img src="/forged-original">', props: '{}' }
  }))
  tabDrafts(sessionStorage, owner).write('editor', 'saved', {
    subject: 'Draft',
    blocks,
    applied: { html: source, model: '' },
    sourceDraft: '<iframe src="/source-draft"></iframe>',
    sourceDirty: true
  })
  const editor = mount(Editor, {
    template: {
      id: 'saved',
      name: 'Notice',
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      templateType: 'CUSTOM',
      subject: 'Notice',
      content: source
    },
    metadata,
    readOnly: false
  })
  try {
    await flush()
    const canvas = editor.root.querySelector('.mail-editor__mail-body')
    assert.doesNotMatch(
      canvas.innerHTML,
      /same-origin|example\.invalid|markdown-image|markdown-target|nested-target|nested-image|style-image|forged-original|RemoteReference/
    )
    assert.equal(canvas.querySelector('a[href],[download],[target],iframe,link,style'), null)
    for (const img of canvas.querySelectorAll('img')) assert.match(img.src, /^data:image\/gif;/)
    assert.equal(canvas.querySelector('img').style.width, '239px')
    assert.equal(canvas.querySelector('img').style.height, '67px')
    assert.match(canvas.textContent, /validation\.style/)
    assert.equal(
      editor.root.querySelector('.mail-editor__source-textarea').value,
      '<iframe src="/source-draft"></iframe>'
    )
  } finally {
    editor.close()
  }
})

test('list and editor preview use the same isolated document and reject unsafe samples before mounting', async () => {
  const { prepareExample } = stubs['../metadata']
  const input = {
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'en',
    subject: 'Notice',
    content: '<p>Original</p>'
  }
  const response =
    '<p><a href="/preview-target" target="_blank"><img src="/preview-image" width="42" height="23"></a>Sample</p>'
  mockApi.previewMailTemplate = async () => ({ subject: 'Sample subject', html: response })
  const example = await prepareExample(input)
  const Preview = stubs['./MailPreviewDialog.vue'].default
  const preview = mount(Preview, { visible: true, metadata, example })
  try {
    await flush()
    const frame = preview.root.querySelector('iframe')
    assert.ok(frame)
    assert.equal(frame.getAttribute('sandbox'), '')
    assert.equal(frame.getAttribute('referrerpolicy'), 'no-referrer')
    assert.doesNotMatch(frame.srcdoc, /preview-target|preview-image|href=|target=/)
    assert.match(frame.srcdoc, /default-src 'none'/)
    assert.match(frame.srcdoc, /width:42px;height:23px/)
    mockApi.previewMailTemplate = async () => ({ subject: 'Bad', html: '<iframe src="/bad">' })
    await assert.rejects(() => prepareExample(input), { message: 'markup' })
  } finally {
    preview.close()
  }
})

test('list preview switches the same isolated document between all three paper widths', async () => {
  const Preview = stubs['./MailPreviewDialog.vue'].default
  const example = { subject: 'Notice', document: '<p>Example</p>' }
  const preview = mount(Preview, { visible: true, metadata, example })
  try {
    const frame = preview.root.querySelector('iframe')
    const switches = preview.root.querySelectorAll('.viewport-switch button')
    assert.equal(switches.length, 3)
    const devices = preview.root.querySelector('.mail-preview__devices')
    assert.ok(devices.previousElementSibling.textContent.endsWith('preview.title'))
    assert.ok(devices.contains(switches[0]))
    assert.equal(switches[0].getAttribute('aria-pressed'), 'true')
    for (const [index, width] of [
      [1, 520],
      [2, 380],
      [0, 640]
    ]) {
      switches[index].click()
      await flush()
      assert.equal(switches[index].getAttribute('aria-pressed'), 'true')
      assert.equal(preview.root.querySelector('iframe'), frame)
      assert.equal(
        frame.parentElement.style.getPropertyValue('--mail-paper-width'),
        String(width + 2)
      )
    }
  } finally {
    preview.close()
  }
})

test('editor preview follows the current paper width without a second switch', async () => {
  sessionStorage.clear()
  const template = {
    id: 'paper-size',
    name: 'Example',
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'en',
    templateType: 'CUSTOM',
    subject: 'Notice',
    content: '<p>Original</p>'
  }
  mockApi.previewMailTemplate = async () => ({ subject: template.subject, html: template.content })
  const editor = mount(Editor, { template, metadata, readOnly: false })
  try {
    const canvas = editor.root.querySelector('.mail-editor__canvas')
    Object.defineProperty(canvas, 'clientWidth', { value: 720 })
    win.dispatchEvent(new win.Event('resize'))
    await flush()
    for (const [device, width] of [
      ['desktop', 640],
      ['mobile', 380],
      ['tablet', 520]
    ]) {
      editor.root.querySelector(`.mail-editor__toolbar button[aria-label$=".${device}"]`).click()
      await flush()
      click(editor.root, 'editor.preview')
      await flush()
      assert.equal(editor.root.querySelectorAll('.viewport-switch').length, 1)
      assert.equal(editor.root.querySelector('.mail-editor__paper').style.width, `${width}px`)
      assert.equal(
        editor.root
          .querySelector('iframe')
          .parentElement.style.getPropertyValue('--mail-paper-width'),
        String(width + 2)
      )
      click(editor.root, 'preview.close')
      await flush()
    }
  } finally {
    editor.close()
  }
})

test('block controls follow the selection, respect move boundaries and operate on the selected block', async () => {
  sessionStorage.clear()
  const template = {
    id: 'block-tools',
    name: 'Block tools',
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'en',
    templateType: 'CUSTOM',
    subject: 'Notice',
    content: '<p>First</p><p>Second</p>'
  }
  const editor = mount(Editor, { template, metadata, readOnly: false })
  const nodes = () => [...editor.root.querySelectorAll('.mail-editor__node')]
  const content = () => nodes().map((node) => node.querySelector('p').textContent)
  const action = (name) => {
    const label = `pages.config.mailTemplate.editor.${name}`
    const button = editor.root.querySelector(
      `.mail-editor__node-actions button[aria-label="${label}"]`
    )
    assert.equal(button?.title, label)
    return button
  }
  try {
    nodes()[0].click()
    await flush()
    assert.ok(action('moveUp').disabled)
    action('moveDown').click()
    await flush()
    assert.deepEqual(content(), ['Second', 'First'])
    assert.ok(action('moveDown').disabled)
    action('moveUp').click()
    await flush()
    assert.deepEqual(content(), ['First', 'Second'])
    action('duplicateBlock').click()
    await flush()
    assert.deepEqual(content(), ['First', 'First', 'Second'])
    assert.ok(nodes()[1].classList.contains('is-selected'))
    action('deleteBlock').click()
    await flush()
    assert.deepEqual(content(), ['First', 'Second'])
    assert.equal(editor.root.querySelector('.mail-editor__node-actions'), null)
    nodes()[1].click()
    await flush()
    action('deleteBlock').click()
    await flush()
    nodes()[0].click()
    await flush()
    assert.deepEqual(content(), ['First'])
    assert.ok(action('moveUp').disabled && action('moveDown').disabled)
  } finally {
    editor.close()
  }
})

test('built-ins and locked layouts show the selected block without mutation controls', async () => {
  for (const readOnly of [true, false]) {
    sessionStorage.clear()
    const editor = mount(Editor, {
      template: {
        id: 'protected-blocks',
        name: 'Protected blocks',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        templateType: readOnly ? 'SYSTEM' : 'CUSTOM',
        subject: 'Notice',
        content: readOnly
          ? '<p>A label that goes well beyond twenty characters</p>'
          : '<p>Hello</p><!--keep--><p>World</p>'
      },
      metadata,
      readOnly
    })
    try {
      editor.root.querySelector('.mail-editor__node').click()
      await flush()
      const badge = editor.root.querySelector('.mail-editor__node-badge')
      assert.ok(badge)
      if (readOnly) {
        const label = editor.root.querySelector('.mail-editor__layer-label')
        assert.match(label.textContent, /beyond twenty characters$/)
        assert.equal(badge.textContent, label.textContent)
      }
      editor.root.querySelector('.mail-editor__layer').dispatchEvent(new win.MouseEvent('dblclick'))
      await flush()
      assert.equal(editor.root.querySelector('.mail-editor__layer-input'), null)
      assert.equal(editor.root.querySelector('.mail-editor__node-actions'), null)
    } finally {
      editor.close()
    }
  }
})

test('editing an authored paragraph through the property input saves its original layout', async () => {
  sessionStorage.clear()
  const calls = []
  mockApi.fetchMailTemplateUpdateContent = async (data) => calls.push(data)
  const input = {
    props: ['modelValue'],
    emits: ['update:modelValue'],
    setup:
      (props, { emit }) =>
      () =>
        h('textarea', {
          value: props.modelValue,
          onInput: (event) => emit('update:modelValue', event.target.value)
        })
  }
  const source =
    '<main style="width:73%"><h2>Heading</h2><p dir="rtl" style="padding:7px;line-height:31px">Before</p></main>'
  const editor = mount(
    Editor,
    {
      template: {
        id: 'styled',
        name: 'Styled notice',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        templateType: 'CUSTOM',
        subject: 'Notice',
        content: source
      },
      metadata,
      readOnly: false
    },
    { ElInput: input }
  )
  try {
    await flush()
    editor.root.querySelectorAll('.mail-editor__node')[1].click()
    await flush()
    const field = editor.root.querySelector('.mail-editor__field textarea')
    assert.ok(field)
    field.value = 'After'
    field.dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
    click(editor.root, '.save')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(calls[0].content, source.replace('Before', 'After'))
  } finally {
    editor.close()
  }
})

test('the actual canvas keeps inherited preformatted whitespace and adjacent inline content together', async () => {
  sessionStorage.clear()
  const source =
    '<div style="white-space:pre"><p>Alpha  Beta&nbsp;Gamma\n\tDelta</p><span>Inline</span> <span>Gap</span><img src="/never-load" width="120" height="60"></div>'
  const editor = mount(Editor, {
    template: {
      id: 'preformatted-canvas',
      name: 'Preformatted',
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      templateType: 'CUSTOM',
      subject: 'Notice',
      content: source
    },
    metadata,
    readOnly: false
  })
  try {
    await flush()
    const canvas = editor.root.querySelector('.mail-editor__mail-body')
    const paragraph = [...canvas.querySelectorAll('p')].find((el) =>
      el.textContent.includes('Alpha')
    )
    assert.ok(paragraph)
    assert.equal(paragraph.textContent, 'Alpha  Beta\u00a0Gamma\n\tDelta')
    const context = paragraph.closest('[style*="white-space"]')
    assert.ok(context, 'the canvas must retain the inherited white-space context')
    assert.equal(context.style.whiteSpace, 'pre')
    const inline = [...canvas.querySelectorAll('span')].find((el) => el.textContent === 'Inline')
    assert.ok(inline)
    assert.equal(inline.nextSibling.textContent, ' ')
    assert.equal(inline.nextElementSibling.textContent, 'Gap')
    assert.equal(inline.parentElement, paragraph.parentElement)
    assert.equal(canvas.querySelector('[src],[href],[target],[download]'), null)
    const image = canvas.querySelector('[role="img"]')
    assert.equal(image.style.width, '120px')
    assert.equal(image.style.height, '60px')
  } finally {
    editor.close()
  }
})

test('the canvas displays the authored paragraph style instead of palette defaults', async () => {
  sessionStorage.clear()
  const editor = mount(Editor, {
    template: {
      id: 'authored-canvas',
      name: 'Authored',
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      templateType: 'CUSTOM',
      subject: 'Notice',
      content: '<p style="font-size:27px;padding:7px">Alpha Beta</p>'
    },
    metadata,
    readOnly: false
  })
  try {
    await flush()
    const paragraph = editor.root.querySelector('.mail-editor__mail-body p')
    assert.equal(paragraph.style.fontSize, '27px')
    assert.equal(paragraph.style.padding, '7px')
    assert.equal(paragraph.textContent, 'Alpha Beta')
  } finally {
    editor.close()
  }
})

test('the actual canvas does not split inline siblings or adjacent text into separate blocks', async () => {
  for (const source of [
    '<span>Inline</span> <span>Gap</span>',
    'Before <span>Inline</span> After'
  ]) {
    sessionStorage.clear()
    const editor = mount(Editor, {
      template: {
        id: 'inline-canvas',
        name: 'Inline',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        templateType: 'CUSTOM',
        subject: 'Notice',
        content: source
      },
      metadata,
      readOnly: false
    })
    try {
      await flush()
      const canvas = editor.root.querySelector('.mail-editor__mail-body')
      assert.equal(canvas.querySelectorAll('.mail-editor__node').length, 1)
      const inline = [...canvas.querySelectorAll('span')].find((el) => el.textContent === 'Inline')
      assert.ok(inline)
      assert.equal(
        inline.parentElement.textContent,
        source.startsWith('Before') ? 'Before Inline After' : 'Inline Gap'
      )
    } finally {
      editor.close()
    }
  }
})

test('refresh reparses an unchanged legacy canvas model without discarding a dirty source draft', async () => {
  sessionStorage.clear()
  const { createBlock } = require('../editor-constants.ts')
  const html = '<div style="white-space:pre"><span>Inline</span> <span>Gap</span></div>'
  const blocks = ['Inline', 'Gap'].map((content) => ({
    ...createBlock('text'),
    props: { content }
  }))
  const model = JSON.stringify(
    blocks.map(({ type, props, original }) => ({ type, props, original }))
  )
  tabDrafts(sessionStorage, owner).write('editor', 'legacy', {
    subject: 'Notice',
    blocks,
    applied: { html, model },
    sourceDraft: '<form>Keep rejected source exactly</form>',
    sourceDirty: true
  })
  const editor = mount(Editor, {
    template: {
      id: 'legacy',
      name: 'Legacy',
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      templateType: 'CUSTOM',
      subject: 'Notice',
      content: '<p>Saved body</p>'
    },
    metadata,
    readOnly: false
  })
  try {
    await flush()
    const canvas = editor.root.querySelector('.mail-editor__mail-body')
    assert.equal(canvas.querySelectorAll('.mail-editor__node').length, 1)
    assert.equal(canvas.querySelector('[style*="white-space"]').style.whiteSpace, 'pre')
    assert.match(canvas.textContent, /Inline Gap/)
    assert.equal(
      editor.root.querySelector('.mail-editor__source-textarea').value,
      '<form>Keep rejected source exactly</form>'
    )
  } finally {
    editor.close()
  }
})

test('list property edits preserve visible numbering and styles through the save request; structural edits keep input and do not submit', async () => {
  sessionStorage.clear()
  const calls = []
  mockApi.fetchMailTemplateUpdateContent = async (data) => calls.push(data)
  const input = {
    props: ['modelValue'],
    emits: ['update:modelValue'],
    setup:
      (props, { emit }) =>
      () =>
        h('textarea', {
          value: props.modelValue,
          onInput: (event) => emit('update:modelValue', event.target.value)
        })
  }
  const source = '<ol start="5" style="padding:7px"><li style="margin:3px">Alpha</li></ol>'
  const editor = mount(
    Editor,
    {
      template: {
        id: 'list',
        name: 'List notice',
        sendType: 'EMAIL_CHANGED_NOTICE',
        language: 'en',
        templateType: 'CUSTOM',
        subject: 'Notice',
        content: source
      },
      metadata,
      readOnly: false
    },
    { ElInput: input }
  )
  try {
    await flush()
    const list = () => editor.root.querySelector('.mail-editor__mail-body ol')
    assert.equal(list().getAttribute('start'), '5')
    assert.equal(list().style.padding, '7px')
    editor.root.querySelector('.mail-editor__node').click()
    await flush()
    const field = editor.root.querySelector('.mail-editor__field textarea')
    assert.equal(field.value, '5. Alpha')
    field.value = '5. Revised'
    field.dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
    assert.equal(list().getAttribute('start'), '5')
    assert.equal(list().querySelector('li').style.margin, '3px')
    assert.equal(list().textContent, 'Revised')
    click(editor.root, '.save')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(calls[0].content, source.replace('Alpha', 'Revised'))
    field.value = '- Revised'
    field.dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
    click(editor.root, '.save')
    await flush()
    assert.equal(calls.length, 1)
    assert.equal(field.value, '- Revised')
    assert.match(editor.root.textContent, /validation\.layout/)
  } finally {
    editor.close()
  }
})

test('a draft storage failure does not report on every keystroke or turn a saved template into a failure', () => {
  const storage = win.Storage.prototype
  const write = storage.setItem
  let drafts
  const page = mount(
    {
      setup() {
        drafts = external['./use-tab-drafts'].useTabDrafts()
        return () => h('div')
      }
    },
    {}
  )
  const before = messages.length
  try {
    const fail = () => {
      throw new Error('internal storage error')
    }
    storage.setItem = fail
    for (let i = 0; i < 4; i++) drafts.write('editor', 'one', { subject: 'sample' })
    assert.deepEqual(messages.slice(before), ['pages.config.mailTemplate.validation.draft'])
    storage.setItem = write
    drafts.write('editor', 'one', { subject: 'saved' })
    assert.equal(drafts.read('editor', 'one').subject, 'saved')
    storage.setItem = fail
    drafts.write('editor', 'one', { subject: 'second failure' })
    assert.equal(messages.length, before + 2)
    assert.equal(drafts.read('editor', 'one').subject, 'saved')
  } finally {
    storage.setItem = write
    page.close()
  }
})

test('renaming a layer survives drafts and saves without altering the email', async () => {
  sessionStorage.clear()
  const calls = []
  mockApi.fetchMailTemplateUpdateContent = async (body) => calls.push(body)
  const template = {
    id: 'rename',
    name: 'Rename',
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'en',
    templateType: 'CUSTOM',
    subject: 'Notice',
    content: '<p>First</p><p>Second</p>'
  }
  const open = () => mount(Editor, { template, metadata, readOnly: false })
  let editor = open()
  const find = (selector) => editor.root.querySelector('.mail-editor__' + selector)
  const rename = async (value, key = 'Enter') => {
    find('layer-label').dispatchEvent(new win.MouseEvent('dblclick', { bubbles: true }))
    await flush()
    const input = find('layer-input')
    assert.equal(document.activeElement, input)
    input.value = value
    if (key) input.dispatchEvent(new win.KeyboardEvent('keydown', { key, bubbles: true }))
    else input.blur()
    await flush()
  }
  try {
    const label = 'Internal <name> that only editors should see'
    await rename('  ' + label + '  ')
    assert.equal(find('layer-label').textContent, label)
    assert.equal(find('node-badge').textContent, label)
    await rename('Cancel', 'Escape')
    assert.equal(find('layer-label').textContent, label)
    editor.close()
    editor = open()
    assert.equal(find('layer-label').textContent, label)
    click(editor.root, '.save')
    await flush()
    assert.deepEqual(calls[0], {
      id: template.id,
      content: template.content,
      layerNames: [label, '']
    })
    editor.close()
    template.layerNames = calls[0].layerNames
    editor = open()
    assert.equal(find('layer-label').textContent, label)
    await rename('  ', '')
    assert.match(find('node-badge').textContent, /First$/)
    click(editor.root, '.save')
    await flush()
    assert.deepEqual(calls[1].layerNames, [])
    await rename('Lead')
    find('node-actions button[aria-label$=".duplicateBlock"]').click()
    await flush()
    find('node-actions button[aria-label$=".moveDown"]').click()
    await flush()
    click(editor.root, '.save')
    await flush()
    assert.deepEqual(calls[2].layerNames, ['Lead', '', 'Lead'])
    const source = find('source-textarea')
    source.value = '<p>Second</p><p>First</p><p>First</p>'
    source.dispatchEvent(new win.Event('input', { bubbles: true }))
    await flush()
    click(editor.root, '.save')
    await flush()
    assert.deepEqual(calls[3].layerNames, ['', 'Lead', 'Lead'])
  } finally {
    editor.close()
  }
})

test('interrupted sidebar drags release the pointer handlers and restore the host styles', async () => {
  sessionStorage.clear()
  const editor = mount(Editor, {
    template: {
      id: 'sidebar',
      name: 'Sidebar',
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      templateType: 'CUSTOM',
      subject: 'Notice',
      content: '<p>Body</p>'
    },
    metadata,
    readOnly: false
  })
  await flush()
  const handle = editor.root.querySelector('.mail-editor__resize-handle--left')
  const sidebar = editor.root.querySelector('.mail-editor__sidebar--left')
  const pointer = (type, clientX) => new win.MouseEvent(type, { clientX })
  document.body.style.cursor = 'pointer'
  try {
    handle.dispatchEvent(pointer('pointerdown', 180))
    assert.equal(document.body.style.userSelect, 'none')
    document.dispatchEvent(pointer('pointercancel', 180))
    assert.equal(document.body.style.cursor, 'pointer')
    const previous = sidebar.style.width
    document.dispatchEvent(pointer('pointermove', 20))
    await flush()
    assert.equal(sidebar.style.width, previous)
    handle.dispatchEvent(pointer('pointerdown', 180))
    assert.equal(document.body.style.cursor, 'col-resize')
  } finally {
    editor.close()
    try {
      assert.equal(document.body.style.cursor, 'pointer')
      assert.equal(document.body.style.userSelect, '')
    } finally {
      document.body.style.cursor = ''
    }
  }
})
