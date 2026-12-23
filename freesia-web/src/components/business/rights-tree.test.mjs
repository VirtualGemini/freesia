import assert from 'node:assert/strict'
import { test } from 'node:test'
import { checkBranch, indexRights, partialRights } from './rights-tree.ts'

test('windowed rights preserve hidden grants, do not select future children and omit partial ancestors', () => {
  const a = { id: 'a' },
    b = { id: 'b' },
    parent = { id: 'page', children: [a, b] },
    root = { id: 'root', children: [parent] }
  const { nodes, parents } = indexRights([root])
  const ids = ['hidden', 'page']
  assert.deepEqual([...partialRights(nodes, new Set(ids))], ['root'])
  const one = checkBranch(b, true, ids, parents)
  assert.deepEqual(one, ['hidden', 'b'])
  assert.deepEqual([...partialRights(nodes, new Set(one))], ['page', 'root'])
  const all = checkBranch(a, true, one, parents)
  assert.deepEqual(new Set(all), new Set(['hidden', 'a', 'b', 'page', 'root']))
  assert.deepEqual(checkBranch(parent, false, all, parents), ['hidden'])
  assert.deepEqual(checkBranch(root, true, [], parents).sort(), ['a', 'b', 'page', 'root'])
})
