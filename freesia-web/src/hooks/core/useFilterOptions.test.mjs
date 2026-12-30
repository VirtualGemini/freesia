import assert from 'node:assert/strict'
import { test } from 'node:test'
import { setImmediate as settle } from 'node:timers/promises'
import { effectScope, ref } from 'vue'
import { useFilterOptions } from './useFilterOptions.ts'

function mount(t) {
  const scope = effectScope()
  const owner = ref('first')
  const visible = ref(true)
  const requests = []
  function load() {
    const request = Promise.withResolvers()
    requests.push(request)
    return request.promise
  }
  t.after(() => scope.stop())
  return { owner, visible, requests, ...scope.run(() => useFilterOptions(owner, visible, load)) }
}

test('switching between two live sessions discards both cached and pending options', async (t) => {
  const { owner, options, loading, requests, refresh, refreshAfterWrite } = mount(t)
  requests[0].resolve(['first'])
  await settle()
  assert.deepEqual(options.value, ['first'])
  const pending = refresh()
  owner.value = 'second'
  assert.equal(options.value, undefined)
  requests[1].resolve(['late'])
  await pending
  assert.equal(options.value, undefined)
  assert.equal(loading.value, true)
  requests[2].resolve(['second'])
  await settle()
  assert.deepEqual(options.value, ['second'])
  owner.value = ''
  assert.equal(options.value, undefined)
  await refreshAfterWrite()
  assert.equal(requests.length, 3)
})

test('each write supersedes earlier reads; hidden writes wait for one new read', async (t) => {
  const { visible, options, requests, loading, refreshAfterWrite } = mount(t)
  const upload = refreshAfterWrite()
  const deletion = refreshAfterWrite()
  requests[1].resolve(['removed'])
  await upload
  assert.equal(loading.value, true)
  requests[2].resolve(['remaining'])
  await deletion
  requests[0].reject(new Error('stale failure'))
  await settle()
  assert.deepEqual(options.value, ['remaining'])
  visible.value = false
  await refreshAfterWrite()
  await refreshAfterWrite()
  assert.equal(requests.length, 3)
  visible.value = true
  requests[3].resolve([])
  await settle()
  visible.value = false
  visible.value = true
  assert.deepEqual(options.value, [])
  assert.equal(requests.length, 4)
})
