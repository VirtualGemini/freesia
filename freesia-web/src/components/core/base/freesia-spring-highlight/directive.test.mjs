import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { setupElementSprings, vSpring, vMenuSpring } from './directive.ts'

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

test('sidebar shares one track with inline items and returns to the latest active route', () => {
  const [root, first, parent] = list()
  const [inline, , child] = list()
  root.className = 'el-menu--vertical'
  first.className = 'el-menu-item is-active'
  parent.className = 'el-sub-menu'
  inline.className = 'el-menu--inline'
  child.className = 'el-menu-item'
  parent.append(inline)
  vMenuSpring.mounted(first)
  vMenuSpring.mounted(child)
  const x = () => root.style.getPropertyValue('--spring-x')
  assert.equal(x(), '0px')
  hover(child)
  hover(inline)
  vMenuSpring.updated(first)
  assert.equal(inline.hasAttribute('data-spring'), false)
  assert.equal(x(), '80px')
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(root.hasAttribute('data-spring-visible'), true)
  assert.equal(x(), '0px')
  hover(first)
  first.classList.remove('is-active')
  child.classList.add('is-active')
  vMenuSpring.updated(child)
  assert.equal(x(), '0px')
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(x(), '80px')
  child.classList.remove('is-active')
  vMenuSpring.updated(child)
  assert.equal(root.hasAttribute('data-spring-visible'), false)
  vMenuSpring.beforeUnmount(child)
  vMenuSpring.beforeUnmount(first)
})

test('sidebar highlight follows the visible fraction of the active branch', () => {
  const [root, parent, other] = list()
  const [inline, , child] = list()
  const title = window.document.createElement('div')
  root.className = 'el-menu--vertical'
  parent.className = 'el-sub-menu is-active is-opened'
  title.className = 'el-sub-menu__title'
  inline.className = 'el-menu--inline'
  child.className = 'el-menu-item is-active'
  other.className = 'el-menu-item'
  parent.append(title, inline)
  let visible = 0
  Object.defineProperties(inline, {
    clientHeight: { get: () => visible },
    scrollHeight: { value: 96 }
  })
  Object.defineProperty(child, 'offsetTop', { value: 96 })
  title.getBoundingClientRect = () => ({ top: 32 })
  child.getBoundingClientRect = () => ({ top: 96 })
  vMenuSpring.mounted(parent)
  const y = () => root.style.getPropertyValue('--spring-y')
  assert.equal(y(), '32px')
  for (const [height, expected] of [
    [48, '64px'],
    [96, '96px']
  ]) {
    visible = height
    hover(other)
    root.dispatchEvent(new window.Event('pointerleave'))
    assert.equal(y(), expected)
  }
  vMenuSpring.beforeUnmount(parent)
})

test('collapsed sidebar keeps the popup trigger highlighted until its submenu closes', () => {
  const [root, first, parent] = list()
  const [, , title] = list()
  root.className = 'el-menu--vertical el-menu--collapse'
  first.className = 'el-menu-item is-active'
  parent.className = 'el-sub-menu'
  title.className = 'el-sub-menu__title'
  parent.append(title)
  vMenuSpring.mounted(parent)
  hover(title)
  parent.classList.add('is-opened')
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  parent.classList.remove('is-opened')
  vMenuSpring.updated(parent)
  assert.equal(root.style.getPropertyValue('--spring-x'), '0px')
  vMenuSpring.beforeUnmount(parent)
})

test('dual sidebar restores its active item on leave without dropping the background', () => {
  const [root, first, second] = list()
  second.className = 'is-active'
  vSpring.mounted(root, { modifiers: { restore: true } })
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  hover(first)
  assert.equal(root.style.getPropertyValue('--spring-x'), '0px')
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(root.hasAttribute('data-spring-visible'), true)
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  vSpring.beforeUnmount(root)
})

test('teleported selects start on the first hover and yield to the combobox keyboard', () => {
  const [root, first, second] = list()
  root.className = 'el-select-dropdown__list'
  first.className = 'el-select-dropdown__item is-selected'
  second.className = 'el-select-dropdown__item'
  const stop = setupElementSprings(window.document)
  window.document.body.append(root)
  hover(first, 'touch')
  assert.equal(root.dataset.spring, undefined)
  hover(first)
  assert.equal(root.style.getPropertyValue('--spring-x'), '0px')
  hover(second)
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  assert.equal(first.classList.contains('is-selected'), true)
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(root.hasAttribute('data-spring-visible'), false)
  window.document.body.dispatchEvent(new window.KeyboardEvent('keydown', { key: 'ArrowDown' }))
  assert.equal(root.dataset.spring, undefined)
  hover(first)
  assert.equal(root.dataset.spring, 'background')
  stop()
  hover(second)
  assert.equal(root.dataset.spring, undefined)
  root.remove()
})

test('tree selects highlight the full row, skip disabled nodes and leave standalone trees alone', () => {
  const [tree, first, second] = list()
  tree.className = 'el-tree'
  first.className = second.className = 'el-tree-node__content'
  const stop = setupElementSprings(window.document)
  window.document.body.append(tree)
  hover(first)
  assert.equal(tree.dataset.spring, undefined)
  const popup = window.document.createElement('div')
  popup.className = 'el-select-dropdown__list'
  window.document.body.append(popup)
  popup.append(tree)
  const node = window.document.createElement('div')
  node.setAttribute('aria-disabled', 'true')
  tree.append(node)
  node.append(second)
  first.innerHTML = '<span class="el-select-dropdown__item"></span>'
  hover(first.firstChild)
  assert.equal(tree.style.getPropertyValue('--spring-width'), '80px')
  hover(second)
  assert.equal(tree.hasAttribute('data-spring-visible'), false)
  stop()
  popup.remove()
})

test('rights trees move between node contents without changing check state', () => {
  const [root, first, second] = list()
  root.className = 'el-tree'
  first.className = second.className = 'el-tree-node__content'
  second.innerHTML = '<input type="checkbox" checked />'
  vSpring.mounted(root, { value: '.el-tree-node__content', modifiers: {} })
  hover(first)
  hover(second.firstChild)
  assert.equal(root.style.getPropertyValue('--spring-x'), '80px')
  assert.equal(second.firstChild.checked, true)
  root.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(root.hasAttribute('data-spring-visible'), false)
  vSpring.beforeUnmount(root)
})

test('tables only highlight full body rows, never headers or individual cells', () => {
  const table = window.document.createElement('div')
  table.innerHTML = `
    <div class="el-table__header-wrapper"><table><thead><tr>
      <th class="el-table__cell"></th><th class="el-table__cell"></th>
    </tr></thead></table></div>
    <div class="el-table__body-wrapper"><div class="el-scrollbar__view"><table><tbody>
      <tr class="el-table__row"><td></td><td></td></tr>
      <tr class="el-table__row"><td></td><td></td></tr>
    </tbody></table></div></div>`
  window.document.body.append(table)
  const stop = setupElementSprings(window.document)
  const header = table.querySelector('.el-table__header-wrapper')
  const body = table.querySelector('.el-scrollbar__view')
  const [first, second] = header.querySelectorAll('th')
  const rows = body.querySelectorAll('tr')
  for (const [index, item] of rows.entries()) {
    Object.defineProperties(item, {
      offsetWidth: { value: 160 },
      offsetTop: { value: index * 40 }
    })
  }
  hover(first)
  hover(second)
  assert.equal(header.dataset.spring, undefined)
  hover(rows[0].firstChild)
  assert.equal(body.style.getPropertyValue('--spring-width'), '160px')
  hover(rows[1].lastChild)
  assert.equal(body.style.getPropertyValue('--spring-y'), '40px')
  body.dispatchEvent(new window.Event('pointerleave'))
  assert.equal(body.hasAttribute('data-spring-visible'), false)
  stop()
  table.remove()
})
