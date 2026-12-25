import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { installComponentDom } from '../../../tests/component-dom.mjs'

installComponentDom()
const require = createRequire(import.meta.url)
const { createApp, h, KeepAlive, nextTick, ref } = require('vue')
const { useOverlayPreparation } = require('./useOverlayPreparation.ts')

test('only the latest row action may open an overlay, including across cached navigation', async (t) => {
  const active = ref(true)
  let actions
  const Page = {
    setup() {
      actions = useOverlayPreparation()
      return () => null
    }
  }
  const app = createApp(() => h(KeepAlive, () => (active.value ? h(Page) : null)))
  app.mount(document.createElement('div'))
  t.after(() => app.unmount())

  const opened = []
  const start = (name) => {
    const result = Promise.withResolvers()
    const done = actions.prepare(name, async (current) => {
      await result.promise
      if (current()) opened.push(name)
    })
    return () => {
      result.resolve()
      return done
    }
  }
  const permissions = start('permissions')
  const details = start('details')
  await permissions()
  assert.equal(actions.preparing.value, 'details')
  await details()
  assert.equal(actions.preparing.value, undefined)

  const stale = start('delete')
  actions.cancel()
  await stale()
  const cached = start('edit')
  active.value = false
  await nextTick()
  active.value = true
  await nextTick()
  await cached()
  await start('reopened')()
  assert.deepEqual(opened, ['details', 'reopened'])
})
