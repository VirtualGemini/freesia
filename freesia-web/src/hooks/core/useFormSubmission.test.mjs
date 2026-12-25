import assert from 'node:assert/strict'
import { test } from 'node:test'
import { effectScope, ref } from 'vue'
import { useFormSubmission } from './useFormSubmission.ts'

function mount(t) {
  const scope = effectScope()
  const visible = ref(false)
  t.after(() => scope.stop())
  return { visible, scope, ...scope.run(() => useFormSubmission(visible)) }
}

test('the lock starts before validation, covers the write and releases for retry', async (t) => {
  const { visible, pending, submit } = mount(t)
  await submit(assert.fail)
  visible.value = true
  const validation = Promise.withResolvers()
  const write = Promise.withResolvers()
  const first = submit(async () => {
    await validation.promise
    await write.promise
  })
  assert.equal(pending.value, true)
  await submit(assert.fail)
  validation.resolve()
  await submit(assert.fail)
  write.reject(new Error('offline'))
  await assert.rejects(first, /offline/)
  assert.equal(pending.value, false)
  await submit(async (current) => assert.ok(current()))
})

test('reopening in the same tick isolates both a late result and its finally block', async (t) => {
  const { visible, pending, submit } = mount(t)
  visible.value = true
  const old = Promise.withResolvers()
  const next = Promise.withResolvers()
  const first = submit(async (current) => {
    await old.promise
    assert.equal(current(), false)
  })
  visible.value = false
  assert.equal(pending.value, true)
  visible.value = true
  assert.equal(pending.value, false)
  const second = submit(async (current) => {
    await next.promise
    assert.ok(current())
  })
  old.resolve()
  await first
  assert.equal(pending.value, true)
  next.resolve()
  await second
  assert.equal(pending.value, false)
})

test('scope disposal invalidates a still-visible form before the next write', async (t) => {
  const { visible, scope, submit } = mount(t)
  visible.value = true
  const job = submit(async (current) => {
    await Promise.resolve()
    assert.equal(current(), false)
  })
  scope.stop()
  await job
  await submit(assert.fail)
})
