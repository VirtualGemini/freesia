import test from 'node:test'
import assert from 'node:assert/strict'
import {
  actionTagType,
  stageTagType,
  formatClient,
  formatCostTime,
  formatLocation,
  logLocation,
  formatBytes,
  formatFallback
} from './utils.ts'
import { OPERATION_TYPE_OPTIONS } from './constants.ts'
import { adjacentPages, linkedQuery } from './log-query.ts'

test('only single, nonempty session and trace values are accepted from a related page', () => {
  assert.deepEqual(linkedQuery({ traceId: 't', sessionId: 's', accountId: 'extra', current: 2 }), {
    sessionId: 's',
    traceId: 't'
  })
  assert.deepEqual(linkedQuery({ traceId: ['t', 'u'], sessionId: '' }), {})
})

test('only operation logs accept a complete archive target with a single exact job ID', () => {
  const targetId = '01912412-2333-7123-8000-123123123abc'
  const target = { targetType: 'LOG_ARCHIVE', targetId }
  assert.deepEqual(
    linkedQuery({ ...target, targetId: targetId.toUpperCase() }, 'operation'),
    target
  )
  for (const kind of ['api', 'login']) assert.deepEqual(linkedQuery(target, kind), {})
  for (const query of [
    { targetId },
    { targetType: target.targetType },
    { ...target, targetType: 'FILE' },
    { ...target, targetId: [targetId] },
    { ...target, targetType: [target.targetType] },
    { ...target, targetId: targetId + ':1' }
  ])
    assert.deepEqual(linkedQuery(query, 'operation'), {})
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

test('archive actions use the classified operation type for both filters and tag colors', () => {
  const types = OPERATION_TYPE_OPTIONS.map((item) => item.value)
  assert.equal(new Set(types).size, types.length)
  for (const [type, color] of Object.entries({
    ARCHIVE: 'primary',
    DOWNLOAD: 'success',
    RETRY: 'warning',
    CLEAN: 'danger'
  })) {
    assert.ok(types.includes(type))
    assert.equal(actionTagType('system:log:archive:retry', type), color)
  }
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
  assert.equal(formatCostTime(null), '')
  assert.equal(formatCostTime(0), '0 ms')
  assert.equal(formatClient('Unknown'), '')
  assert.equal(formatClient(null), '')
  assert.equal(formatClient('Chrome'), 'Chrome')
  assert.equal(formatLocation(' ', 'unknown', null), '')
  assert.equal(formatLocation('中国', null, '广州'), '中国 / 广州')
  assert.equal(formatBytes(0), '0 B')
  assert.equal(formatBytes(undefined), '')
  assert.equal(formatFallback('  '), '')
  assert.equal(formatFallback([null, ' ']), '')
  assert.notEqual(formatFallback([0, false]), '')
  assert.equal(formatFallback(false), 'false')
  assert.equal(formatFallback(0), '0')
  assert.equal(formatFallback('-'), '-')
})

test('login stages use distinct plain tag colors and tolerate unknown stages', () => {
  assert.deepEqual(['password', 'email_code', 'mfa', 'logout'].map(stageTagType), [
    'primary',
    'success',
    'warning',
    'info'
  ])
  assert.equal(stageTagType(undefined), 'info')
  assert.equal(stageTagType('future'), 'info')
})

test('log location switches from the same snapshot and falls back for older responses', () => {
  const row = {
    countryName: '美国',
    locationI18n: {
      zh: { country: '美国', city: '洛杉矶' },
      en: { country: 'United States', city: 'Los Angeles' }
    }
  }
  assert.equal(logLocation(row, 'en'), 'United States / Los Angeles')
  assert.equal(logLocation(row, 'zh'), '美国 / 洛杉矶')
  assert.equal(logLocation({ countryName: '美国' }, 'zh'), '美国')
  assert.equal(logLocation(undefined, 'en'), '')
})
