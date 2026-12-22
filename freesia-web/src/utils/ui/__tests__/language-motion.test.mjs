import assert from 'node:assert/strict'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { changeLanguageWithMotion, trackTranslation } from '../language-motion.ts'

const { JSDOM } = createRequire(import.meta.url)(process.env.MAIL_TEMPLATE_JSDOM || 'jsdom')

test('animate only visible translations and release the text on interaction', async (t) => {
  const { window } = new JSDOM('<button>保存</button><time>12:00</time><p>取消</p>', {
    pretendToBeVisual: true
  })
  t.after(() => window.close())
  const { document, Text, MutationObserver, AbortController, getComputedStyle } = window
  const [button, time, offscreen] = document.body.children
  window.CSS = { highlights: new Map() }
  window.Highlight = class extends Array {}
  window.matchMedia = () => ({ matches: false })
  Object.assign(globalThis, {
    window,
    document,
    Text,
    MutationObserver,
    AbortController,
    getComputedStyle,
    CSS: window.CSS,
    Highlight: window.Highlight,
    innerHeight: 200,
    innerWidth: 320,
    requestAnimationFrame: window.requestAnimationFrame,
    cancelAnimationFrame: window.cancelAnimationFrame
  })
  window.Range.prototype.getBoundingClientRect = function () {
    const top = this.startContainer.parentNode === offscreen ? 400 : 10
    return { top, bottom: top + 16, left: 0, right: 50, width: 50, height: 16 }
  }
  window.Element.prototype.checkVisibility = () => true
  document.elementFromPoint = () => document.body
  await changeLanguageWithMotion(() => {
    button.textContent = trackTranslation('Save')
    time.firstChild.data = '12:00 PM'
    offscreen.firstChild.data = trackTranslation('Cancel')
  })
  assert.equal(document.querySelector('.freesia-language-ghosts').textContent, '保存')
  assert.equal(button.textContent, 'Save')
  assert.equal(window.CSS.highlights.size, 2)
  window.dispatchEvent(new window.Event('scroll'))
  assert.equal(document.querySelector('.freesia-language-ghosts'), null)
  assert.equal(window.CSS.highlights.size, 0)
  window.matchMedia = () => ({ matches: true })
  await changeLanguageWithMotion(() => {
    button.textContent = trackTranslation('保存')
  })
  assert.equal(button.textContent, '保存')
  assert.equal(window.CSS.highlights.size, 0)
})
