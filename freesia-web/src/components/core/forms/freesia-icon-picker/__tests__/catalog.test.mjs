import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { icons, info } from '@iconify-json/ri'
import { splitIcons } from '../../../../../../tooling/remix-icons.ts'
import { catalog, categories, search } from '../icons.ts'

const find = (query, category = '', style = 'all') => search(catalog, query, category, style)

test('every visible Remix Icon has tags and appears once, including unsuffixed names', () => {
  const visible = Object.keys(icons.icons).filter((name) => !icons.icons[name].hidden)
  assert.equal(info.version, '4.8.0')
  assert.equal(info.license.spdx, 'Apache-2.0')
  assert.equal(catalog.length, 3188)
  assert.deepEqual(catalog.map((entry) => entry.name).sort(), visible.sort())
  assert.equal(Object.keys(categories).length, 20)
  assert.equal(find('', '', 'line').length, 1519)
  assert.equal(find('', '', 'fill').length, 1519)
  assert.equal(find('ri:align-right')[0].style, '')
  assert.equal(find('ri:pie-chart-line')[0].id, 'ri:pie-chart-line')
  const tags = readFileSync(
    new URL('../../../../../../vendor/remix-icon/tags.json', import.meta.url)
  )
  assert.equal(
    createHash('sha256').update(tags).digest('hex'),
    'cab63cd51f7efff82b19ead3bb06aacd2a6b938718c0ee1b34aa0e9dac53d1df'
  )
})

test('search orders exact matches before business terms, prefixes, tags and category labels', () => {
  assert.equal(find('')[0].id, 'ri:dashboard-line')
  assert.equal(find(' RI:MAIL-FILL ')[0].id, 'ri:mail-fill')
  assert.deepEqual(
    find('pie chart')
      .slice(0, 2)
      .map((item) => item.id),
    ['ri:pie-chart-line', 'ri:pie-chart-fill']
  )
  assert.equal(find('用户').length, 146)
  assert.equal(find('用户', '', 'fill').length, 73)
  assert.equal(find('角色')[0].base, 'team')
  assert.equal(find('storage')[0].base, 'hard-drive-3')
  assert.ok(find('键盘').some((item) => item.base === 'keyboard'))
  assert.ok(find('monitoring').some((item) => item.base === 'dashboard'))
  for (const [category, label] of Object.entries(categories)) {
    const group = find('', category)
    assert.ok(group.length > 0)
    for (const query of [category, label]) assert.equal(find(query, category).length, group.length)
  }
})

test('invalid input and names outside the custom list cannot become selections', () => {
  for (const input of ['ri:no-such-icon', '<svg></svg>', 'mdi:home', 'constructor']) {
    assert.deepEqual(find(input), [])
  }
  const subset = catalog.filter((entry) => entry.id === 'ri:mail-line')
  assert.deepEqual(search(subset, 'ri:mail-fill', '', 'all'), [])
  assert.deepEqual(search(subset, '邮件', '', 'line'), subset)
})

test('switching styles reuses the first lazy chunk for the initial grid and scroll buffer', () => {
  const { common, chunks } = splitIcons(new Set(['home-4-line', 'apps-2-fill']))
  // Ten columns, six visible rows and up to four buffered rows.
  for (const style of ['all', 'line', 'fill']) {
    for (const { name } of find('', '', style).slice(0, 100)) {
      assert.ok(common.icons[name] || chunks[0].data.icons[name], `${style}: ${name}`)
    }
  }
})

test('local chunks cover every icon, hidden name and alias without the picker or public API', () => {
  const { common, chunks, featured } = splitIcons(new Set(['pie-chart-line', 'home-4-line']))
  assert.equal(Object.keys(common.icons).length, 2)
  assert.equal(
    chunks.reduce((sum, { data }) => sum + Object.keys(data.icons).length, 2),
    Object.keys(icons.icons).length + Object.keys(icons.aliases).length
  )
  for (const name of [...Object.keys(icons.icons), ...Object.keys(icons.aliases)]) {
    const chunk = featured.includes(name) ? chunks[0] : chunks.find(({ last }) => name <= last)
    const icon = common.icons[name] ?? chunk?.data.icons[name]
    assert.equal(icon?.body, icons.icons[icons.aliases[name]?.parent ?? name].body, name)
  }
})
