import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { vSpring, vMenuSpring } from './directive.ts'

const { JSDOM } = createRequire(import.meta.url)(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')
const { window } = new JSDOM()
for (const key of ['window', 'Node', 'Element']) {
  Object.defineProperty(globalThis, key, { configurable: true, value: window[key] })
}

function list() {
  const root = window.document.createElement('ul')
  root.innerHTML = '<li></li><li></li>'
  // A popover at scaleY(0) has layout dimensions but zero client rects.
  Array.from(root.children).forEach((item, index) => {
    Object.defineProperties(item, {
      offsetLeft: { value: index * 80 },
      offsetWidth: { value: 80 },
      offsetHeight: { value: 32 }
    })
  })
  return [root, ...root.children]
}

function hover(item, pointerType = 'mouse') {
  const event = new window.MouseEvent('pointerover', { bubbles: true })
  Object.defineProperty(event, 'pointerType', { value: pointerType })
  item.dispatchEvent(event)
}

test('underline follows the confirmed selection, not hover or an unconfirmed click', () => {
  const [root, first, second] = list()
  first.className = 'is-active'
  vSpring.mounted(root, { modifiers: { underline: true } })
  assert.equal(root.dataset.spring, 'underline')
  assert.equal(root.style.getPropertyValue('--spring-height'), '32px')
  hover(second)
  second.click()
  assert.equal(root.style.getPropertyValue('--spring-x'), '0px')
  first.className = ''
  second.className = 'is-active'
  vSpring.updated(root)
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  vSpring.beforeUnmount(root)
  assert.equal(root.dataset.spring, undefined)
  assert.equal(root.style.getPropertyValue('--spring-x'), '')
})

test('hover ignores touch and disabled items and pauses during sorting', () => {
  const [root, first, second] = list()
  second.setAttribute('aria-disabled', 'true')
  vSpring.mounted(root, { modifiers: { sortable: true } })
  const visible = () => root.hasAttribute('data-spring-visible')
  hover(first, 'touch')
  assert.equal(visible(), false)
  hover(first)
  assert.equal(visible(), true)
  hover(second)
  assert.equal(visible(), false)
  hover(first)
  root.dispatchEvent(new window.Event('start'))
  hover(first)
  assert.equal(visible(), false)
  root.dispatchEvent(new window.Event('end'))
  hover(first)
  assert.equal(visible(), true)
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(visible(), false)
  vSpring.beforeUnmount(root)
  hover(first)
  assert.equal(visible(), false)
})

test('horizontal menu items share one underline until the last item unmounts', () => {
  const [root, first, second] = list()
  root.className = 'el-menu--horizontal'
  second.className = 'el-menu-item is-active'
  vMenuSpring.mounted(first)
  vMenuSpring.mounted(second)
  vMenuSpring.beforeUnmount(first)
  assert.equal(root.dataset.spring, 'underline')
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  vMenuSpring.beforeUnmount(second)
  assert.equal(root.dataset.spring, undefined)
})
