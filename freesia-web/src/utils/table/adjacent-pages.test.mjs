import test from 'node:test'
import assert from 'node:assert/strict'
import { adjacentPages } from './adjacent-pages.ts'

test('only an adjacent page with the same filters and page size uses the last boundary', async () => {
  const calls = []
  const page = adjacentPages(async ({ cursor, current }) => {
    calls.push(cursor)
    return { nextCursor: `after-${current}` }
  })
  await page({ current: 1, size: 20, traceId: 'a', __operationLogQuery: true })
  await page({ current: 2, size: 20, traceId: 'a' })
  await page({ current: 2, size: 20, traceId: 'a' })
  await page({ current: 4, size: 20, traceId: 'a' })
  await page({ current: 5, size: 20, traceId: 'b' })
  await page({ current: 6, size: 30, traceId: 'b' })
  assert.deepEqual(calls, [undefined, 'after-1', undefined, undefined, undefined, undefined])
})

test('a late response cannot replace a newer boundary and retry after a failure fetches fresh data', async () => {
  const stale = Promise.withResolvers()
  const calls = []
  const page = adjacentPages(async ({ cursor, sessionId }) => {
    calls.push(cursor)
    if (sessionId === 'old') return stale.promise
    if (cursor) throw new Error('offline')
    return { nextCursor: 'new-page' }
  })
  const started = page({ current: 1, sessionId: 'old' })
  await page({ current: 1, sessionId: 'new' })
  stale.resolve({ nextCursor: 'outdated' })
  await started
  await assert.rejects(page({ current: 2, sessionId: 'new' }), /offline/)
  await page({ current: 2, sessionId: 'new' })
  assert.deepEqual(calls, [undefined, undefined, 'new-page', undefined])
})

test('mail boundaries follow page, not current, and resets discard in-flight work', async () => {
  const calls = []
  const stale = Promise.withResolvers()
  const load = adjacentPages(async ({ page, cursor }) => {
    calls.push(cursor)
    if (page === 5) return stale.promise
    return { nextCursor: page === 8 ? null : 'after-' + page }
  }, 'page')
  await load({ page: 3, size: 20 })
  await load({ page: 4, size: 20 })
  const pending = load({ page: 5, size: 20 })
  load.reset()
  stale.resolve({ nextCursor: 'stale' })
  await pending
  await load({ page: 6, size: 20 })
  load.reset()
  await load({ page: 7, size: 20 })
  await load({ page: 8, size: 20, accountId: 'other' })
  await load({ page: 9, size: 20, accountId: 'other' })
  assert.deepEqual(calls, [
    undefined,
    'after-3',
    'after-4',
    undefined,
    undefined,
    undefined,
    undefined
  ])
})
