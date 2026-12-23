import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { changeLanguageWithMotion, trackTranslation } from '../language-motion.ts'

const { JSDOM } = createRequire(import.meta.url)(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')

test('sweep the final label in place without copying or splitting the previous translation', async (t) => {
  const { window } = new JSDOM(
    '<button><span>Add Group</span></button><time>12:00</time><p>Cancel</p><div>Search</div>',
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
      backgroundImage: 'none',
      backgroundColor: el === filled ? 'red' : 'rgba(0, 0, 0, 0)'
    }),
    innerHeight: 200,
    innerWidth: 320
  })
  window.Range.prototype.getBoundingClientRect = function () {
    const top = this.startContainer.parentNode === offscreen ? 400 : 10
    return { top, bottom: top + 16, left: 10, right: 60, width: 50, height: 16 }
  }
  window.Element.prototype.checkVisibility = () => true
  document.elementFromPoint = () => document.body
  window.HTMLElement.prototype.animate = function (frames) {
    const { promise: finished, resolve } = Promise.withResolvers()
    const animation = { el: this, frames, finished, cancel: resolve }
    animations.push(animation)
    return animation
  }
  await changeLanguageWithMotion(() => {
    label.textContent = trackTranslation('新增分组')
    time.firstChild.data = '12:00 PM'
    offscreen.firstChild.data = trackTranslation('取消')
    filled.firstChild.data = trackTranslation('搜索')
  })
  assert.equal(animations.length, 1)
  assert.equal(animations[0].el, label)
  assert.deepEqual(
    animations[0].frames.map((frame) => frame.backgroundPositionX),
    ['-90px', '10px']
  )
  assert.equal(label.hasAttribute('data-language-reveal'), true)
  assert.equal(button.textContent, '新增分组')
  assert.equal(label.childNodes.length, 1)
  assert.ok(!document.body.textContent.includes('Add Group'))
  window.dispatchEvent(new window.Event('scroll'))
  assert.equal(label.hasAttribute('data-language-reveal'), false)

  const text = label.firstChild
  await changeLanguageWithMotion(() => {
    text.data = trackTranslation('Add Group')
  })
  assert.equal(label.firstChild, text)
  assert.equal(animations.length, 2)
  animations[1].cancel()
  await new Promise(setImmediate)
  assert.equal(label.hasAttribute('data-language-reveal'), false)
  window.matchMedia = () => ({ matches: true })
  await changeLanguageWithMotion(() => {
    label.textContent = trackTranslation('新增分组')
  })
  assert.equal(button.textContent, '新增分组')
  assert.equal(animations.length, 2)
})

test('disabling language motion applies immediately without inspecting the document', async () => {
  let applied = 0
  await changeLanguageWithMotion(() => {
    applied++
  }, false)
  assert.equal(applied, 1)
})
