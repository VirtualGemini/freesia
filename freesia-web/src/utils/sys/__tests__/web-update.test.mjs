import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { observeWebUpdates } from '../web-update.ts'

const { JSDOM } = createRequire(import.meta.url)(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const html = (id) => `<script type="module" src="/assets/index-${id}.js"></script>`
const flush = () => new Promise((resolve) => setImmediate(resolve))

test('only verified asset changes prompt once and background tabs defer checks', async (t) => {
  const { window } = new JSDOM(html('old'))
  const { document, DOMParser, AbortController } = window
  Object.assign(globalThis, { window, document, DOMParser, AbortController })
  t.after(() => window.close())
  const responses = [new Error('offline'), 'gateway', html('old'), html('new')]
  const request = t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/app/index.html')
    assert.equal(options.cache, 'no-store')
    const response = responses.shift()
    if (response instanceof Error) throw response
    return new Response(response)
  })
  const notify = t.mock.fn()
  const stop = observeWebUpdates('/app/', notify)
  const preload = () => window.dispatchEvent(new window.Event('vite:preloadError'))
  preload()
  assert.equal(request.mock.callCount(), 0)
  Object.defineProperty(document, 'hidden', { value: false })
  document.dispatchEvent(new window.Event('visibilitychange'))
  await flush()
  for (let i = 0; i < 2; i++) {
    preload()
    await flush()
  }
  assert.equal(notify.mock.callCount(), 0)
  preload()
  preload()
  await flush()
  preload()
  assert.equal(request.mock.callCount(), 4)
  assert.equal(notify.mock.callCount(), 1)
  stop()
})
