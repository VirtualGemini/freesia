import { test } from 'node:test'
import assert from 'node:assert/strict'

globalThis.__APP_VERSION__ = 'test'
const { recentIcons, rememberIcon } = await import('../recent.ts')
const data = new Map()
Object.defineProperty(globalThis, 'localStorage', {
  value: {
    getItem: (key) => data.get(key) ?? null,
    setItem: (key, value) => data.set(key, value)
  }
})

test('recent choices are isolated by account, most recent first, deduplicated and bounded', () => {
  rememberIcon('', 'ri:mail-fill')
  assert.equal(data.size, 0)
  for (let i = 1; i <= 12; i++) rememberIcon('alice', `ri:number-${i}`)
  rememberIcon('alice', 'ri:number-4')
  assert.equal(recentIcons('alice').length, 10)
  assert.deepEqual(recentIcons('alice').slice(0, 2), ['ri:number-4', 'ri:number-12'])
  assert.equal(new Set(recentIcons('alice')).size, 10)
  assert.deepEqual(recentIcons('bob'), [])
  rememberIcon('bob', 'ri:mail-line')
  assert.deepEqual(recentIcons('bob'), ['ri:mail-line'])
  assert.ok(!recentIcons('alice').includes('ri:mail-line'))
})

test('unavailable or damaged browser storage does not block choosing an icon', () => {
  data.set('freesia-admin-vtest-recent-icons-bob', 'broken')
  assert.deepEqual(recentIcons('bob'), [])
  localStorage.getItem = localStorage.setItem = () => {
    throw new Error('Storage unavailable')
  }
  assert.deepEqual(recentIcons('alice'), [])
  assert.doesNotThrow(() => rememberIcon('alice', 'ri:dashboard-line'))
})
