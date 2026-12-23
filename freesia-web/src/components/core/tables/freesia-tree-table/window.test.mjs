import assert from 'node:assert/strict'
import { test } from 'node:test'
import { rowWindow, visibleRows } from './window.ts'

test('a 5000-node chain remains iterative, ordered and bounded at either scroll edge', () => {
  const nodes = Array.from({ length: 5000 }, (_, i) => ({ id: String(i) }))
  for (let i = 1; i < nodes.length; i++) nodes[i - 1].children = [nodes[i]]
  const open = new Set(nodes.map((n) => n.id))
  const rows = visibleRows([nodes[0]], open)
  assert.equal(rows.at(-1).depth, 4999)
  for (const size of [41, 49, 57])
    for (const top of [0, 413, 5000 * size]) {
      const { start, end, before, after } = rowWindow(rows.length, top, 575, size)
      assert.ok(end - start < 25)
      assert.equal(before + (end - start) * size + after, 5000 * size)
    }
  open.delete('12')
  assert.equal(visibleRows([nodes[0]], open).length, 13)
})
