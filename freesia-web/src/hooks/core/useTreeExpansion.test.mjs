import assert from 'node:assert/strict'
import { test } from 'node:test'
import { shallowRef, watch } from 'vue'
import { useTreeExpansion } from './useTreeExpansion.ts'

test('one update expands all branches and keeps manual state across sorting and filtering', () => {
  const rows = shallowRef(
    Array.from({ length: 500 }, (_, i) => ({ id: String(i), children: [{ id: `c${i}` }] }))
  )
  const state = useTreeExpansion(rows)
  let updates = 0
  watch(state.expandedKeys, () => updates++, { flush: 'sync' })
  state.toggleExpand()
  assert.equal(updates, 1)
  assert.equal(state.expandedKeys.value.length, 500)
  state.changeBranch(rows.value[0], false)
  assert.equal(state.isExpanded.value, false)
  const before = rows.value
  rows.value = [before[1]]
  assert.deepEqual(state.expandedKeys.value, ['1'])
  rows.value = [...before].reverse()
  assert.equal(state.expandedKeys.value.length, 499)
  state.setExpanded(false)
  assert.deepEqual(state.expandedKeys.value, [])
})
