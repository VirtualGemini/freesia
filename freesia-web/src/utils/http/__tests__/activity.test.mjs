import assert from 'node:assert/strict'
import { test } from 'node:test'
import { clearActivityThrottle, observeActivity } from '../activity.ts'

function tab(session, send) {
  const listeners = new Map()
  const page = {
    visibilityState: 'visible',
    addEventListener: (event, callback) => listeners.set(event, callback),
    removeEventListener: (event) => listeners.delete(event)
  }
  const { stop, report } = observeActivity(page, session, send)
  return {
    page,
    stop,
    report,
    fire: (type, isTrusted = true) => listeners.get(type)?.({ isTrusted, type })
  }
}

test('only visible user actions report, with one slot per stable session across tabs', async (t) => {
  // Node versions without Web Locks still exercise the serialized critical section.
  if (!globalThis.navigator?.locks) {
    let pending = Promise.resolve()
    Object.defineProperty(globalThis, 'navigator', {
      configurable: true,
      value: { locks: { request: (_, callback) => (pending = pending.then(callback)) } }
    })
  }
  const storage = new Map()
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: (key) => storage.get(key) ?? null,
      setItem: (key, value) => storage.set(key, value),
      removeItem: (key) => storage.delete(key)
    }
  })
  let now = 100_000
  t.mock.method(Date, 'now', () => now)
  let session = ''
  const calls = []
  const open = () =>
    tab(
      () => session,
      async (...args) => calls.push(args)
    )
  const one = open()
  const two = open()
  await one.fire('click')
  session = 'first'
  one.page.visibilityState = 'hidden'
  await one.fire('keydown')
  await one.report()
  await two.fire('click', false)
  await two.fire('visibilitychange')
  assert.deepEqual(calls, [])
  one.page.visibilityState = 'visible'
  await Promise.all([one.fire('pointerdown'), two.fire('click')])
  const reloaded = open()
  await reloaded.fire('click')
  reloaded.stop()
  now += 59_999
  await two.fire('keydown')
  assert.deepEqual(calls, [[]])
  now++
  await two.fire('keydown')
  now += 5 * 60_000
  assert.equal(calls.length, 2)
  await one.report()
  await two.fire('wheel')
  assert.equal(calls.length, 3)
  session = 'second'
  await one.fire('click')
  assert.equal(calls.length, 4)
  one.stop()
  now += 60_000
  await one.fire('click')
  assert.equal(calls.length, 4)
  two.stop()
  assert.equal(storage.size, 1)
  clearActivityThrottle()
  assert.equal(storage.size, 0)
})
