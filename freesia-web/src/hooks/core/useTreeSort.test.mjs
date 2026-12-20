import assert from 'node:assert/strict'
import { test } from 'node:test'
import { shallowRef } from 'vue'
import { useTreeSort } from './useTreeSort.ts'

test('tree sorting keeps siblings together, preserves ties and restores the source order', () => {
  const early = { id: 'early', created: 1, edited: 4 }
  const late = { id: 'late', created: 2, edited: 3 }
  const tied = { id: 'tied', created: 2, edited: 5 }
  const parent = { created: 3, edited: 6, children: [late, early, tied] }
  const other = { created: 2, edited: 7 }
  const rows = shallowRef([parent, other])
  const { sortedRows, handleSortChange } = useTreeSort(
    () => rows.value,
    (row, prop) => row[prop]
  )
  handleSortChange({ prop: 'created', order: 'ascending' })
  assert.deepEqual(sortedRows.value, [other, { ...parent, children: [early, late, tied] }])
  handleSortChange({ prop: 'created', order: 'descending' })
  assert.deepEqual(sortedRows.value, [{ ...parent, children: [late, tied, early] }, other])
  handleSortChange({ prop: 'edited', order: 'descending' })
  rows.value = [parent]
  assert.deepEqual(sortedRows.value, [{ ...parent, children: [tied, early, late] }])
  handleSortChange({ prop: 'edited', order: null })
  assert.equal(sortedRows.value, rows.value)
  assert.deepEqual(parent.children, [late, early, tied])
})
