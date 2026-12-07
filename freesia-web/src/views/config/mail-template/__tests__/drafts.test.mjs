import assert from 'node:assert/strict'
import { test } from 'node:test'
import { tabDrafts } from '../drafts.ts'

test('refresh resumes only the same owner, session, and source; late writes after logout or unmount cannot recreate drafts', () => {
  const data = new Map()
  const storage = {
    getItem: (k) => data.get(k) ?? null,
    setItem: (k, v) => data.set(k, v),
    removeItem: (k) => data.delete(k)
  }
  let owner = { account: 'alice', session: 'first' }
  const open = () => tabDrafts(storage, () => owner)
  const before = open()
  before.write('copy', 'a', { name: 'copy a' })
  before.write('edit', 'a', { name: 'edit a' })
  before.write('copy', 'b', { name: 'copy b' })
  assert.deepEqual(open().read('copy', 'a'), { name: 'copy a' })
  assert.deepEqual(open().read('edit', 'a'), { name: 'edit a' })
  assert.equal(open().read('create', ''), null)
  assert.ok([...data.keys()].every((k) => k.startsWith('freesia:mail-template:')))
  owner = { account: 'bob', session: 'second' }
  assert.equal(open().read('copy', 'a'), null)
  data.clear()
  before.write('copy', 'a', { name: 'late' })
  assert.equal(data.size, 0)
  owner = { account: 'alice', session: 'first' }
  before.close()
  before.write('edit', 'a', { name: 'late' })
  assert.equal(data.size, 0)
})
