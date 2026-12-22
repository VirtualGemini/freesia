import assert from 'node:assert/strict'
import { test } from 'node:test'
import { effectScope, nextTick, ref } from 'vue'
import { useHighlightOverlap } from './useHighlightOverlap.ts'

test('hover keeps the previous icon colored until half its area is uncovered, even on reversal', async () => {
  const scope = effectScope()
  const target = ref()
  const { highlightRef, highlightedItems } = scope.run(() =>
    useHighlightOverlap(() => target.value)
  )
  const frames = new Map()
  let id = 0
  globalThis.requestAnimationFrame = (fn) => {
    frames.set(++id, fn)
    return id
  }
  globalThis.cancelAnimationFrame = (frame) => frames.delete(frame)
  const box = (left) => ({ left, right: left + 44, top: 0, bottom: 44, width: 44, height: 44 })
  let x = 0
  highlightRef.value = { getBoundingClientRect: () => box(x), getAnimations: () => [{}] }
  async function enter(index) {
    highlightedItems.set(index, { getBoundingClientRect: () => box(index * 44) })
    target.value = index
    await nextTick()
  }
  try {
    await enter(0)
    await enter(1)
    assert.deepEqual([...highlightedItems.keys()], [0, 1])
    x = 22
    const tick = frames.get(id)
    frames.delete(id)
    tick()
    assert.deepEqual([...highlightedItems.keys()], [1])
    x = 44
    await enter(0)
    assert.deepEqual([...highlightedItems.keys()], [1, 0])
    await enter(1)
    assert.deepEqual([...highlightedItems.keys()], [1])
    assert.equal(frames.size, 0)
    target.value = undefined
    await nextTick()
    assert.equal(highlightedItems.size, 0)
  } finally {
    scope.stop()
    delete globalThis.requestAnimationFrame
    delete globalThis.cancelAnimationFrame
  }
})

test('a custom release threshold includes both endpoints and stops tracking once settled', async () => {
  const scope = effectScope()
  const target = ref(0)
  let threshold = 0
  const { highlightRef, highlightedItems } = scope.run(() =>
    useHighlightOverlap(
      () => target.value,
      () => threshold
    )
  )
  const item = { left: 0, top: 0, right: 100, bottom: 100, width: 100, height: 100 }
  let frame
  globalThis.requestAnimationFrame = (fn) => {
    frame = fn
    return 1
  }
  globalThis.cancelAnimationFrame = () => {
    frame = undefined
  }
  try {
    for (const [value, remaining, sliding, retained] of [
      [0, 1, true, true],
      [0, 0, true, false],
      [0.25, 26, true, true],
      [0.25, 25, true, false],
      [1, 100, true, false],
      [0, 0.01, false, false]
    ]) {
      threshold = value
      highlightRef.value = {
        getBoundingClientRect: () => ({ ...item, right: remaining }),
        getAnimations: () => (sliding ? [{}] : [])
      }
      const previous = target.value
      highlightedItems.set(previous, { getBoundingClientRect: () => item })
      highlightedItems.set(++target.value, { getBoundingClientRect: () => item })
      await nextTick()
      assert.equal(highlightedItems.has(previous), retained)
      assert.equal(!!frame, retained)
      highlightedItems.clear()
    }
  } finally {
    scope.stop()
    delete globalThis.requestAnimationFrame
    delete globalThis.cancelAnimationFrame
  }
})
