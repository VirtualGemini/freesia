import assert from 'node:assert/strict'
import { test } from 'node:test'
import { checkBranch, indexRights, partialRights } from './rights-tree.ts'

function windowed(root, initial = []) {
  const { nodes, parents } = indexRights([
    root,
    ...Array.from({ length: 200 }, (_, i) => ({ id: `extra-${i}` }))
  ])
  let ids = initial
  const partial = () => partialRights(nodes, new Set(ids))
  function toggle(row, checked) {
    ids = checkBranch(row, checked, ids, parents, partial())
    return ids
  }
  return { partial, toggle }
}

test('windowed organizations never infer a grant for a sole parent or all siblings', () => {
  const a = { id: 'a' },
    b = { id: 'b' }
  const parent = { id: 'parent', children: [a] }
  const root = { id: 'root', children: [parent, b] }
  const { partial, toggle } = windowed(root, ['hidden'])
  assert.deepEqual(toggle(a, true), ['hidden', 'a'])
  assert.deepEqual(toggle(b, true), ['hidden', 'a', 'b'])
  assert.deepEqual([...partial()], ['parent', 'root'])
  assert.deepEqual(toggle(root, true).toSorted(), ['a', 'b', 'hidden', 'parent', 'root'])
  assert.deepEqual(toggle(a, false), ['hidden', 'b'])
  assert.deepEqual(toggle(root, false), ['hidden'])
})

test('windowed menus keep partial paths and hidden grants without selecting new children', () => {
  const a = { id: 'a' },
    b = { id: 'b' }
  const page = { id: 'page', menuType: 'menu', children: [a, b] }
  const root = { id: 'root', menuType: 'menu', children: [page] }
  const { partial, toggle } = windowed(root, ['hidden', 'root', 'page', 'a'])
  assert.deepEqual([...partial()], ['page', 'root'])
  assert.deepEqual(toggle(a, false), ['hidden'])
  assert.deepEqual(toggle(b, true), ['hidden', 'b', 'page', 'root'])
  assert.deepEqual([...partial()], ['page', 'root'])
  assert.deepEqual(toggle(a, true).toSorted(), ['a', 'b', 'hidden', 'page', 'root'])
  assert.equal(partial().size, 0)
  assert.deepEqual(toggle(page, false), ['hidden'])
})

test('a partial sibling cannot grant an independent menu action', () => {
  const a = { id: 'a' },
    b = { id: 'b' },
    c = { id: 'c' }
  const page = { id: 'page', menuType: 'menu', children: [a, b] }
  const root = { id: 'root', menuType: 'menu', authMark: 'custom:page:manage', children: [page, c] }
  const { toggle } = windowed(root)
  assert.deepEqual(toggle(a, true), ['a', 'page'])
  assert.deepEqual(toggle(c, true), ['a', 'page', 'c'])
  assert.deepEqual(toggle(b, true), ['a', 'page', 'c', 'b', 'root'])
  assert.deepEqual(toggle(root, false), [])
})
