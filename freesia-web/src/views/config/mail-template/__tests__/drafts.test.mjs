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

test('a failed draft read cannot be mistaken for an empty slot or destroy the unread copy', () => {
  const data = new Map()
  let blocked = false
  const drafts = tabDrafts(
    {
      getItem(key) {
        if (blocked) throw new Error('storage read unavailable')
        return data.get(key) ?? null
      },
      setItem: (key, value) => data.set(key, value),
      removeItem: (key) => data.delete(key)
    },
    () => ({ account: 'a', session: 'one' })
  )
  drafts.write('editor', 'first', { text: 'original' })
  blocked = true
  assert.throws(() => drafts.read('editor', 'first'), { category: 'draft' })
  blocked = false
  drafts.write('editor', 'first', { text: 'autosaved' })
  drafts.remove('editor', 'first')
  drafts.write('editor', 'second', { text: 'other' })
  assert.deepEqual(drafts.read('editor', 'first'), { text: 'original' })
  assert.deepEqual(drafts.read('editor', 'second'), { text: 'other' })
  drafts.remove('editor', 'first')
  assert.equal(drafts.read('editor', 'first'), null)
})
