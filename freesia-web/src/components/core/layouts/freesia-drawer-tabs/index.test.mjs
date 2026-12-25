import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { readFileSync } from 'node:fs'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../../tests/component-dom.mjs'

const win = installComponentDom({ globals: ['ResizeObserver'] })
const require = createRequire(import.meta.url)
const { createApp, h, nextTick, ref } = require('vue')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')

function loadTabs() {
  const source = readFileSync(new URL('./index.vue', import.meta.url), 'utf8')
  const script = compileScript(parse(source).descriptor, {
    id: 'drawer-tabs',
    inlineTemplate: true
  })
  const { outputText } = ts.transpileModule(script.content, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const imports = {
    'vue-i18n': { useI18n: () => ({ t: (key) => key, locale: ref('zh') }) },
    '@/hooks/core/useHorizontalDragScroll': require('../../../../hooks/core/useHorizontalDragScroll.ts')
  }
  const exports = {}
  compileFunction(outputText, ['require', 'exports'])(
    (key) => imports[key] ?? require(key),
    exports
  )
  return exports.default
}

test('drawer navigation follows the measured tab strip, not the space left by the arrows', async (t) => {
  const observed = new Set()
  let measure
  t.mock.property(
    globalThis,
    'ResizeObserver',
    class {
      constructor(callback) {
        measure = callback
      }
      observe(node) {
        observed.add(node)
      }
      disconnect() {
        observed.clear()
      }
    }
  )
  const app = createApp(loadTabs(), {
    variant: 'edit',
    modelValue: 'profile',
    tabTransitionReady: true
  })
  app.component('ElTabs', () =>
    h('div', { class: 'el-tabs__nav-scroll' }, [h('div', { class: 'el-tabs__nav' })])
  )
  app.component('ElButton', ({ disabled }) => h('button', { disabled }))
  const host = document.createElement('div')
  app.mount(host)
  try {
    const shell = host.querySelector('.tab-scroll-shell')
    const scroller = host.querySelector('.el-tabs__nav-scroll')
    assert.ok(observed.has(scroller))
    assert.ok(observed.has(scroller.firstChild))
    let width = 400
    Object.defineProperty(shell, 'clientWidth', { get: () => width })
    Object.defineProperties(scroller, {
      scrollWidth: { value: 316 },
      clientWidth: { get: () => width - (shell.classList.contains('is-scrollable') ? 56 : 0) }
    })
    measure()
    await nextTick()
    assert.equal(host.querySelectorAll('button').length, 0)
    width = 288
    measure()
    await nextTick()
    const [left, right] = host.querySelectorAll('button')
    assert.ok(left.disabled)
    assert.ok(!right.disabled)
    scroller.scrollLeft = 84
    scroller.dispatchEvent(new win.Event('scroll'))
    await nextTick()
    assert.ok(!left.disabled)
    assert.ok(right.disabled)
    width = 330
    measure()
    await nextTick()
    assert.equal(host.querySelectorAll('button').length, 0)
  } finally {
    app.unmount()
  }
  assert.equal(observed.size, 0)
})
