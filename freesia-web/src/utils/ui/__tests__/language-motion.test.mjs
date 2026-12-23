import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { changeLanguageWithMotion } from '../language-motion.ts'

const { JSDOM } = createRequire(import.meta.url)(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')

test('sweep the final label in place without copying or splitting the previous translation', async (t) => {
  const { window } = new JSDOM(
    '<button><span>Add Group</span></button><time>12:00</time><p>Cancel</p><div>Search<i class="el-icon"></i>tail</div><b data-language-static>Freesia</b><i class="el-icon">Icon</i><input type="password">',
    { pretendToBeVisual: true }
  )
  t.after(() => window.close())
  const { document, Text, MutationObserver, AbortController } = window
  const [button, time, offscreen, filled] = document.body.children
  const label = button.firstChild
  const animations = []
  window.CSS = { supports: () => true }
  window.matchMedia = () => ({ matches: false })
  Object.assign(globalThis, {
    window,
    document,
    Text,
    MutationObserver,
    AbortController,
    getComputedStyle: (el) => ({
      display: el === filled ? 'flex' : 'block',
      textAlign: el === filled || el === time ? 'center' : 'left',
      backgroundImage: 'none',
      overflowX: 'visible',
      overflowY: 'visible',
      backgroundColor: el === filled ? 'red' : 'rgba(0, 0, 0, 0)'
    }),
    innerHeight: 200,
    innerWidth: 320
  })
  window.Range.prototype.getBoundingClientRect = function () {
    const top = this.startContainer.parentNode === offscreen ? 400 : 10
    const left = this.startContainer.data === 'tail' ? 80 : 10
    return { top, bottom: top + 16, left, right: left + 50, width: 50, height: 16 }
  }
  window.Element.prototype.checkVisibility = () => true
  // A fixed column obscures the midpoint, but not the entire label.
  document.elementFromPoint = () => offscreen
  window.HTMLElement.prototype.getBoundingClientRect = () => ({ left: 0, width: 150 })
  time.getBoundingClientRect = () => ({ left: 0, width: 70 })
  window.HTMLElement.prototype.animate = function (frames) {
    const { promise: finished, resolve } = Promise.withResolvers()
    const animation = { el: this, frames, finished, cancel: resolve }
    animations.push(animation)
    return animation
  }
  for (let i = 0; i < 110; i++) {
    const el = document.createElement('span')
    el.textContent = 'Freesia'
    document.body.append(el)
  }
  await changeLanguageWithMotion(() => {
    label.textContent = '新增分组'
    time.firstChild.data = '12:00 PM'
    offscreen.firstChild.data = '取消'
    filled.firstChild.data = '搜索'
  })
  assert.equal(animations.length, 113)
  assert.deepEqual(
    animations.find((a) => a.el === time).frames.map((frame) => frame.backgroundPositionX),
    ['calc(50% - 50px)', 'calc(50% + 50px)']
  )
  assert.equal(animations.find((a) => a.el === filled).frames[1].backgroundPositionX, '10px')
  assert.equal(animations.find((a) => a.el === filled).frames[0].backgroundSize, '360px 100%')
  assert.ok(!animations.some((a) => a.el.matches('i,b,input,p')))
  assert.equal(animations[0].el, label)
  assert.deepEqual(
    animations[0].frames.map((frame) => frame.backgroundPositionX),
    ['-90px', '10px']
  )
  assert.equal(label.hasAttribute('data-language-reveal'), true)
  assert.equal(button.textContent, '新增分组')
  assert.equal(label.childNodes.length, 1)
  assert.ok(!document.body.textContent.includes('Add Group'))
  button.dispatchEvent(new window.Event('scroll'))
  assert.equal(label.hasAttribute('data-language-reveal'), true)
  window.dispatchEvent(new window.Event('scroll'))
  assert.equal(label.hasAttribute('data-language-reveal'), false)

  const text = label.firstChild
  // A scrolling tab strip shows only the first 10px of the label at measurement time.
  globalThis.innerWidth = 20
  await changeLanguageWithMotion(() => {
    text.data = 'Add Group'
  })
  assert.equal(label.firstChild, text)
  assert.equal(animations[113].el, label)
  assert.equal(animations[113].frames[0].backgroundSize, '150px 100%')
  assert.equal(animations.length, 226)
  animations.forEach((a) => a.cancel())
  await new Promise(setImmediate)
  assert.equal(label.hasAttribute('data-language-reveal'), false)
  window.matchMedia = () => ({ matches: true })
  await changeLanguageWithMotion(() => {
    label.textContent = '新增分组'
  })
  assert.equal(button.textContent, '新增分组')
  assert.equal(animations.length, 226)
})

test('disabling language motion applies immediately without inspecting the document', async () => {
  let applied = 0
  await changeLanguageWithMotion(() => {
    applied++
  }, false)
  assert.equal(applied, 1)
})
