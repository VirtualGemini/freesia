import assert from 'node:assert/strict'
import { after, test } from 'node:test'
import { installComponentDom } from '../../../tests/component-dom.mjs'

const win = installComponentDom({
  visual: true,
  globals: ['MutationObserver', 'localStorage', 'requestAnimationFrame', 'cancelAnimationFrame']
})
globalThis.__APP_VERSION__ = 'test'
after(() => delete globalThis.__APP_VERSION__)
const { setupHighlightDirective } = await import('./highlight.ts')
const { createApp } = await import('vue')
const flush = () => new Promise((resolve) => setImmediate(resolve))
const html = '<pre><code class="language-javascript">const x = 1;\nconst y = 2;</code></pre>'

function mount(t, content, load) {
  const app = createApp({})
  setupHighlightDirective(app, load)
  const directive = app.directive('highlight')
  const el = document.createElement('div')
  el.innerHTML = content
  directive.mounted(el)
  const stop = () => directive.unmounted(el)
  t.after(stop)
  return { el, stop, update: () => directive.updated(el) }
}

test('ordinary text and already decorated blocks do not request the language bundle', async (t) => {
  const load = t.mock.fn()
  const { el, update } = mount(t, '<pre>plain</pre>', load)
  el.innerHTML = '<pre><code data-highlighted="true">done</code></pre>'
  update()
  await flush()
  assert.equal(load.mock.callCount(), 0)
})

test('the default loader highlights newly inserted code once with line numbers and copy control', async (t) => {
  const { el, update } = mount(t, '<pre></pre>')
  const done = new Promise((resolve) => {
    const observer = new MutationObserver(() => {
      if (!el.querySelector('.copy-button')) return
      observer.disconnect()
      resolve()
    })
    observer.observe(el, { subtree: true, childList: true })
  })
  el.querySelector('pre').innerHTML = '<code class="language-javascript">const a = 1;\na++</code>'
  await done
  update()
  assert.equal(el.querySelector('.hljs-keyword').textContent, 'const')
  assert.equal(el.querySelectorAll('.line-number').length, 2)
  assert.equal(el.querySelectorAll('.copy-button').length, 1)
})

test('updates share a pending import and only decorate the latest content', async (t) => {
  const pending = Promise.withResolvers()
  const load = t.mock.fn(() => pending.promise)
  const { el, update } = mount(t, html, load)
  const stale = el.firstChild
  el.innerHTML = html.replace('x', 'newValue')
  update()
  const highlightElement = t.mock.fn()
  pending.resolve({ highlightElement })
  await flush()
  assert.equal(load.mock.callCount(), 1)
  assert.equal(highlightElement.mock.callCount(), 1)
  assert.equal(stale.querySelector('.copy-button'), null)
  assert.match(el.textContent, /newValue/)
})

test('a failed import leaves readable text and retries on reconnect', async (t) => {
  const load = t.mock.fn(async () => ({ highlightElement() {} }))
  load.mock.mockImplementationOnce(async () => {
    throw new Error('offline')
  })
  const { el } = mount(t, html, load)
  await flush()
  assert.equal(el.innerHTML, html)
  win.dispatchEvent(new win.Event('online'))
  await flush()
  assert.equal(load.mock.callCount(), 2)
  assert.equal(el.querySelectorAll('.copy-button').length, 1)
})

test('unmount ignores pending imports and cancels subsequent batches', async (t) => {
  const pending = Promise.withResolvers()
  const slow = mount(t, html, () => pending.promise)
  slow.stop()
  const highlightElement = t.mock.fn()
  pending.resolve({ highlightElement })
  const many = mount(t, html.repeat(12), async () => ({ highlightElement }))
  await flush()
  assert.equal(many.el.querySelectorAll('.copy-button').length, 10)
  many.stop()
  win.dispatchEvent(new win.Event('online'))
  await new Promise((resolve) => win.requestAnimationFrame(resolve))
  assert.equal(slow.el.innerHTML, html)
  assert.equal(highlightElement.mock.callCount(), 10)
})
