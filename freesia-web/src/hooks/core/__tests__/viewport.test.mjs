import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { installComponentDom } from '../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
const win = installComponentDom()
const { effectScope, nextTick } = require('vue')
const { useViewportSize } = require('../useViewportSize.ts')

test('viewport listeners live until the last consumer leaves and restart at the current size', async () => {
  const first = effectScope()
  const second = effectScope()
  const viewport = first.run(useViewportSize)
  assert.equal(second.run(useViewportSize), viewport)
  await nextTick()
  first.stop()
  win.innerWidth = 680
  win.dispatchEvent(new win.Event('resize'))
  assert.equal(viewport.width.value, 680)
  second.stop()
  win.innerWidth = 1200
  win.dispatchEvent(new win.Event('resize'))
  assert.equal(viewport.width.value, 680)
  const next = effectScope()
  assert.equal(next.run(useViewportSize).width.value, 1200)
  next.stop()
})
