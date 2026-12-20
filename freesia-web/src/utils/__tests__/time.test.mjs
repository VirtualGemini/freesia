import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  applyDisplayPreferences,
  deviceTimeZone,
  displayTimeZone,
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
