import assert from 'node:assert/strict'
import { test } from 'node:test'
import { setImmediate as settle } from 'node:timers/promises'
import { effectScope, ref } from 'vue'
import { useLogOptions } from './filter-options.ts'

function mount(t) {
  const scope = effectScope()
  const active = ref(true)
  const visible = ref(false)
  const requests = []
  function load() {
    const request = Promise.withResolvers()
    requests.push(request)
    return request.promise
  }
  t.after(() => scope.stop())
  return {
    scope,
    active,
    visible,
    requests,
    ...scope.run(() => useLogOptions(active, visible, load))
  }
}

test('opening and refreshing share one in-flight read, including an empty result', async (t) => {
  const { visible, refresh, requests, select } = mount(t)
  visible.value = true
  visible.value = false
  visible.value = true
  void refresh()
  assert.equal(requests.length, 1)
  assert.equal(select('httpStatuses').loading, true)
  requests[0].resolve({ httpStatuses: [] })
  await settle()
  visible.value = false
  visible.value = true
  assert.deepEqual(select('httpStatuses').options, [])
  assert.equal(select('httpStatuses').loading, false)
  assert.equal(requests.length, 1)
})

test('hidden refresh invalidates a slow response and a failed read can be retried', async (t) => {
  const { visible, refresh, requests, select } = mount(t)
  visible.value = true
  visible.value = false
  await refresh()
  assert.equal(requests.length, 1)
  visible.value = true
  requests[1].reject(new Error('offline'))
  await settle()
  assert.equal(select('stages').loading, false)
  visible.value = false
  visible.value = true
  requests[2].resolve({ stages: ['mfa'] })
  await settle()
  requests[0].resolve({ stages: ['stale'] })
  await settle()
  assert.deepEqual(select('stages').options, [{ label: 'mfa', value: 'mfa' }])
})

test('losing access or disposing the view fences both requests and results', async (t) => {
  const { scope, active, visible, refresh, requests, select } = mount(t)
  visible.value = true
  requests[0].resolve({ modules: ['role'] })
  await settle()
  assert.deepEqual(select('modules').options, [{ label: 'role', value: 'role' }])
  const slow = refresh()
  active.value = false
  await refresh()
  assert.equal(requests.length, 2)
  assert.deepEqual(select('modules').options, [])
  active.value = true
  requests[1].resolve({ modules: ['stale'] })
  await slow
  assert.deepEqual(select('modules').options, [])
  assert.equal(select('modules').loading, true)
  assert.equal(requests.length, 3)
  scope.stop()
  requests[2].resolve({ modules: ['late'] })
  await settle()
  assert.deepEqual(select('modules').options, [])
  assert.equal(select('modules').loading, false)
  void refresh()
  assert.equal(requests.length, 3)
})
