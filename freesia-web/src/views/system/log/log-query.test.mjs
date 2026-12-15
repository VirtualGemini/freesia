import test from 'node:test'
import assert from 'node:assert/strict'
import { logTitleKey } from '../../../utils/navigation/log-titles.ts'
import { actionTagType, formatClient, formatCostTime } from './utils.ts'
import { adjacentPages, linkedQuery } from './log-query.ts'

test('only single, nonempty session and trace values are accepted from a related page', () => {
  assert.deepEqual(linkedQuery({ traceId: 't', sessionId: 's', accountId: 'extra', current: 2 }), {
    sessionId: 's',
    traceId: 't'
  })
  assert.deepEqual(linkedQuery({ traceId: ['t', 'u'], sessionId: '' }), {})
})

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

test('built-in log titles follow the UI language without replacing edited titles', () => {
  assert.equal(logTitleKey('OperationLog', '操作审计'), 'menus.log.operation')
  assert.equal(logTitleKey('ApiLog', 'Access Logs'), 'menus.log.api')
  assert.equal(logTitleKey('ApiLogClean', '全部清空访问日志'), 'menus.log.apiClean')
  assert.equal(logTitleKey('OperationLog', 'Custom History'), undefined)
  assert.equal(logTitleKey('Custom', '操作日志'), undefined)
})

test('operation colors, missing durations and unidentified browsers retain their distinct displays', () => {
  for (const [action, color] of Object.entries({
    create: 'success',
    update: 'primary',
    'delete-batch': 'danger',
    force: 'warning',
    clean: 'warning',
    query: 'info'
  }))
    assert.equal(actionTagType(`system:log:${action}`), color)
  assert.equal(formatCostTime(null), '-')
  assert.equal(formatCostTime(0), '0 ms')
  assert.equal(formatClient('Unknown', '未知'), '未知')
  assert.equal(formatClient(null, 'Unknown'), 'Unknown')
  assert.equal(formatClient('Chrome', '未知'), 'Chrome')
})
