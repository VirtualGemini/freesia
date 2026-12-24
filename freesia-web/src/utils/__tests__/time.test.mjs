import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  applyDisplayPreferences,
  deviceTimeZone,
  displayTimeZone,
  displayCalendarDate,
  previousDisplayMonth,
  formatDisplayTime
} from '../time.ts'
import { timeZoneGroups, zoneLabel, zoneOffset } from '../time-zones.ts'

test('the two-level menu includes each browser region once in both languages', () => {
  const expected = new Set(Intl.supportedValuesOf('timeZone'))
  const groups = timeZoneGroups(null, 'zh')
  const all = groups.flatMap(({ children }) => children)
  assert.equal(all.length, expected.size)
  assert.deepEqual(new Set(all.map(({ value }) => value)), expected)
  assert.deepEqual(
    new Set(
      timeZoneGroups(null, 'en').flatMap(({ children }) => children.map((city) => city.value))
    ),
    expected
  )
  for (const group of groups) {
    assert.match(group.label, /\p{Script=Han}/u)
    for (const city of group.children) {
      assert(city.value.startsWith(`${group.value}/`))
      assert(!city.label.includes('/'))
    }
  }
  assert.equal(zoneLabel('Asia/Shanghai', 'zh'), '上海')
  assert.equal(zoneLabel('America/Argentina/Buenos_Aires', 'en'), 'Buenos Aires')
  assert.equal(zoneLabel('America/Indiana/Knox', 'zh'), '诺克斯')
  assert.equal(zoneLabel('Asia/New_Place', 'zh'), 'New Place')
})

test('an existing IANA alias is selected without duplicating the city or rewriting the saved ID', () => {
  for (const selected of ['Asia/Kathmandu', 'Asia/Katmandu']) {
    const group = timeZoneGroups(selected, 'zh').find(({ value }) => value === 'Asia')
    const matches = group.children.filter(({ label }) => label === '加德满都')
    assert.deepEqual(
      matches.map(({ value }) => value),
      [selected]
    )
  }
  applyDisplayPreferences('Etc/GMT-8', 'zh')
  assert.equal(displayTimeZone(), 'Etc/GMT-8')
  applyDisplayPreferences(null, 'zh')
  assert.equal(displayTimeZone(), deviceTimeZone())
})

test('offsets and displayed times follow local daylight saving and non-hour offsets', () => {
  const winter = new Date('2026-01-01T12:00:00Z')
  const summer = new Date('2026-07-01T12:00:00Z')
  assert.equal(zoneOffset('UTC', winter), 'UTC+00:00')
  assert.equal(zoneOffset('Asia/Kathmandu', winter), 'UTC+05:45')
  assert.equal(zoneOffset('Asia/Kolkata', summer), 'UTC+05:30')
  assert.equal(zoneOffset('America/New_York', winter), 'UTC-05:00')
  assert.equal(zoneOffset('America/New_York', summer), 'UTC-04:00')
  applyDisplayPreferences('America/New_York', 'en')
  const options = { timeStyle: 'short', hourCycle: 'h23' }
  assert.equal(formatDisplayTime(winter, options), '07:00')
  assert.equal(formatDisplayTime(summer, options), '08:00')
  applyDisplayPreferences(null, 'zh')
})

test('archive defaults and cleanup clocks follow the account rather than the browser calendar', () => {
  const midnight = new Date('2024-02-29T18:30:00Z')
  const run = '2024-03-01T03:00:00Z'
  const clock = { timeStyle: 'short', hourCycle: 'h23' }
  try {
    applyDisplayPreferences('Asia/Kathmandu', 'zh')
    assert.equal(displayCalendarDate(midnight), '2024-03-01')
    assert.deepEqual(previousDisplayMonth(midnight), ['2024-02-01T00:00:00', '2024-02-29T23:59:59'])
    assert.equal(formatDisplayTime(run, clock), '08:45')
    applyDisplayPreferences('America/New_York', 'en')
    assert.equal(displayCalendarDate(midnight), '2024-02-29')
    assert.deepEqual(previousDisplayMonth(midnight), ['2024-01-01T00:00:00', '2024-01-31T23:59:59'])
    assert.equal(formatDisplayTime(run, clock), '22:00')
    assert.equal(formatDisplayTime('2024-07-01T03:00:00Z', clock), '23:00')
    assert.deepEqual(previousDisplayMonth(new Date('2025-01-10T00:00:00Z')), [
      '2024-12-01T00:00:00',
      '2024-12-31T23:59:59'
    ])
  } finally {
    applyDisplayPreferences(null, 'zh')
  }
})

test('absent and invalid times stay blank but epoch zero remains a timestamp', () => {
  for (const value of [null, undefined, '', '   ', 'invalid-time', new Date(NaN)]) {
    assert.equal(formatDisplayTime(value), '')
  }
  assert.notEqual(formatDisplayTime(0), '')
  assert.equal(formatDisplayTime(0), formatDisplayTime(new Date(0)))
})
