import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { observeWebUpdates } from '../web-update.ts'

const { JSDOM } = createRequire(import.meta.url)(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const html = (id) => `<script type="module" src="/assets/index-${id}.js"></script>`
const flush = () => new Promise((resolve) => setImmediate(resolve))

test('only verified asset changes prompt once and background tabs defer checks', async (t) => {
  const { window } = new JSDOM(html('old'), { url: 'https://app.invalid/app/' })
  const { document, DOMParser, AbortController } = window
  Object.assign(globalThis, { window, document, DOMParser, AbortController })
  t.after(() => window.close())
  const responses = [
    new Error('offline'),
    'gateway',
    html('old'),
    html('new').replace('/assets/', '/app/assets/') +
      '<link rel="stylesheet" href="/app/assets/index-new.css">' +
      '<link rel="stylesheet" href="//other.invalid/app/assets/index-new.css">' +
      '<link rel="stylesheet" href="/api/other-page.css">'
  ]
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
  assert.deepEqual(
    Array.from(document.querySelectorAll('link[rel="prefetch"]'), (el) => el.href),
    ['https://app.invalid/app/assets/index-new.js', 'https://app.invalid/app/assets/index-new.css']
  )
  stop()
})

test('successive deployments share one prompt across concurrent checks and remounts', async (t) => {
  const { window } = new JSDOM(html('old'), { pretendToBeVisual: true })
  const { document, DOMParser, AbortController } = window
  Object.assign(globalThis, { window, document, DOMParser, AbortController })
  t.after(() => window.close())
  let build = 0
  const request = t.mock.method(globalThis, 'fetch', async () => new Response(html(++build)))
  const notify = t.mock.fn()
  const online = () => window.dispatchEvent(new window.Event('online'))
  const stop = observeWebUpdates('/', notify)
  const stopSecond = observeWebUpdates('/', notify)
  online()
  await flush()
  assert.equal(notify.mock.callCount(), 1)
  stop()
  stopSecond()

  const calls = request.mock.callCount()
  const stopRemounted = observeWebUpdates('/', notify)
  online()
  document.dispatchEvent(new window.Event('visibilitychange'))
  window.dispatchEvent(new window.Event('vite:preloadError'))
  await flush()
  assert.equal(notify.mock.callCount(), 1)
  assert.equal(request.mock.callCount(), calls)
  assert.equal(document.querySelectorAll('link[rel="prefetch"]').length, 1)
  stopRemounted()
})
