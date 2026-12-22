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
  highlightRef.value = { getBoundingClientRect: () => box(x) }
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
