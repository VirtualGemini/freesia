import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { installComponentDom } from '../../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
const win = installComponentDom({ html: '<main></main>', visual: true })
const { createApp, h, KeepAlive, nextTick, ref } = require('vue')
const { useEditorWorkspace } = require('../use-editor-workspace.ts')

test('cached workspace stops dragging and ignores zero-sized detached canvas measurements', async (t) => {
  const visible = ref(true)
  let workspace
  let width = 780
  let reads = 0
  const editor = {
    setup() {
      workspace = useEditorWorkspace()
      workspace.restoreWorkspace({ viewport: 'tablet' })
      return () =>
        h('div', { ref: workspace.workspaceRef }, [
          h('main', {
            ref: (el) => {
              workspace.canvasRef.value = el
              if (el)
                Object.defineProperty(el, 'clientWidth', {
                  get() {
                    reads++
                    return el.isConnected ? width : 0
                  }
                })
            }
          })
        ])
    }
  }
  win.innerWidth = 1600
  const app = createApp({
    render: () => h(KeepAlive, () => (visible.value ? h(editor) : null))
  })
  app.mount('main')
  t.after(() => app.unmount())
  await nextTick()
  assert.equal(workspace.viewport.value, 'tablet')
  document.body.style.cursor = 'crosshair'
  const start = workspace.leftSidebarWidth.value
  workspace.startSidebarResize('left', new win.MouseEvent('pointerdown', { clientX: 50 }))
  assert.equal(document.body.style.cursor, 'col-resize')
  visible.value = false
  await nextTick()
  const before = reads
  win.dispatchEvent(new win.Event('resize'))
  document.dispatchEvent(new win.MouseEvent('pointermove', { clientX: 90 }))
  await nextTick()
  assert.equal(reads, before)
  assert.equal(document.body.style.cursor, 'crosshair')
  assert.equal(document.body.style.userSelect, '')
  assert.equal(workspace.leftSidebarWidth.value, start)
  visible.value = true
  await nextTick()
  assert.equal(workspace.viewport.value, 'tablet')
  width = 400
  win.dispatchEvent(new win.Event('resize'))
  await nextTick()
  assert.equal(workspace.viewport.value, 'mobile')
})
