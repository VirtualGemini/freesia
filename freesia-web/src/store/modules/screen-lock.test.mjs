import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createScreenLock } from './screen-lock.ts'

function tab() {
  const entries = new Map()
  return {
    entries,
    getItem: (key) => entries.get(key) ?? null,
    setItem: (key, value) => entries.set(key, value),
    removeItem: (key) => entries.delete(key)
  }
}

test('the local cover survives reload only for its original tab and session', async () => {
  const storage = tab()
  const original = createScreenLock(() => storage)
  original.restore('session-a')
  await original.lock('local-demo')
  assert.equal(original.isLock.value, true)
  assert.deepEqual([...storage.entries.keys()], ['freesia-admin:screen-lock:v1'])
  assert.equal([...storage.entries.values()].join('').includes('local-demo'), false)
  const otherTab = createScreenLock(tab)
  otherTab.restore('session-a')
  assert.equal(otherTab.isLock.value, false)
  const restored = createScreenLock(() => storage)
  restored.restore('session-a')
  assert.equal(restored.isLock.value, true)
  assert.equal(await restored.unlock('wrong'), false)
  assert.equal(restored.isLock.value, true)
  assert.equal(await restored.unlock('local-demo'), true)
  assert.equal(restored.isLock.value, false)
  assert.equal(storage.entries.size, 0)
  await restored.lock('other-demo')
  restored.restore('session-b')
  assert.equal(restored.isLock.value, false)
  assert.equal(storage.entries.size, 0)
})

test('logout discards the local cover and an unfinished lock cannot recreate it', async () => {
  const storage = tab()
  const screen = createScreenLock(() => storage)
  screen.restore('session-a')
  const pending = screen.lock('local-demo')
  screen.clear()
  await pending
  assert.equal(storage.entries.size, 0)
  assert.equal(screen.isLock.value, false)
})

test('unavailable tab storage does not break account restoration or logout', async () => {
  const unavailable = () => {
    throw new Error('unavailable')
  }
  const screen = createScreenLock(unavailable)
  screen.restore('session-a')
  await assert.rejects(screen.lock('local-demo'), /unavailable/)
  assert.equal(screen.isLock.value, false)
  screen.clear()
})
