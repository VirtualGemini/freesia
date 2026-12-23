import assert from 'node:assert/strict'
import { test } from 'node:test'
import { rowWindow, transitionRows, visibleRows } from './window.ts'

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

test('a fold keeps displaced siblings and only animates changed children in the viewport', () => {
  const [a, b, c, child, leaf] = ['a', 'b', 'c', 'child', 'leaf'].map((id) => ({ id }))
  const compact = [a, b, c]
  const expanded = [a, child, leaf, b]
  const expected = { rows: [a, child, leaf, b, c], moving: [child, leaf] }
  assert.deepEqual(transitionRows(compact, expanded, true), expected)
  assert.deepEqual(transitionRows(expanded, compact, false), expected)
  assert.equal(transitionRows(compact, compact, true), undefined)
  assert.equal(transitionRows(expanded, [b, c], false), undefined)
})

test('a fold reuses the mounted window when no siblings need to be added', () => {
  const [parent, child, sibling] = ['a', 'child', 'b'].map((id) => ({ id }))
  const expanded = [parent, child, sibling]
  const compact = [parent, sibling]
  assert.equal(transitionRows(expanded, compact, false).rows, expanded)
  assert.equal(transitionRows(compact, expanded, true).rows, expanded)
})

test('short folds do not remount the table for siblings displaced only in overscan', () => {
  const compact = Array.from({ length: 17 }, (_, i) => ({ id: String(i) }))
  const children = ['x', 'y', 'z'].map((id) => ({ id }))
  const expanded = [compact[0], ...children, ...compact.slice(1, 14)]
  assert.equal(transitionRows(compact, expanded, true, 13).rows, expanded)
  assert.equal(transitionRows(expanded, compact, false, 13).rows, expanded)
  assert.deepEqual(transitionRows(expanded, compact, false, 15).rows, [...expanded, compact[14]])
})
