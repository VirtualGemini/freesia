import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { test } from 'node:test'
import { compileFunction } from 'node:vm'
import { installComponentDom } from '../../../../../../tests/component-dom.mjs'

const require = createRequire(import.meta.url)
const win = installComponentDom({ html: '<main></main>' })
const { createApp, nextTick } = require('vue')
const { parse, compileScript } = require('@vue/compiler-sfc')
const ts = require('typescript')

function mount() {
  const frames = new Map()
  let id = 0
  const bus = require('mitt')()
  const images = []
  const url = new URL('../index.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(url, 'utf8'), { filename: url.pathname })
  const script = compileScript(descriptor, { id: 'fireworks', inlineTemplate: true }).content
  const { outputText } = ts.transpileModule(script, {
    compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.CommonJS }
  })
  const exports = {}
  compileFunction(outputText, [
    'require',
    'exports',
    'requestAnimationFrame',
    'cancelAnimationFrame',
    'Image'
  ])(
    (key) => {
      if (key.endsWith('.png')) return { default: 'artwork' }
      if (key === '@/utils/sys') return { mittBus: bus }
      if (key === '@/utils/sys/logger') return { logger: console }
      return require(key)
    },
    exports,
    (callback) => {
      frames.set(id, callback)
      return id++
    },
    (key) => frames.delete(key),
    class {
      constructor() {
        images.push(this)
      }
    }
  )
  const app = createApp(exports.default)
  app.mount('main')
  const canvas = document.querySelector('canvas')
  let contexts = 0
  canvas.getContext = () => {
    contexts++
    return new Proxy({}, { get: () => () => {} })
  }
  const burst = (image) => bus.emit('triggerFireworks', image)
  const shortcut = () =>
    win.dispatchEvent(new win.KeyboardEvent('keydown', { key: 'p', ctrlKey: true, shiftKey: true }))
  return { app, canvas, contexts: () => contexts, burst, shortcut, images, frames }
}

test('fireworks share one frame loop, release the idle canvas and restart on demand', async () => {
  const { app, canvas, contexts, burst, shortcut, frames, images } = mount()
  await nextTick()
  assert.equal(canvas.width, 0)
  assert.equal(frames.size, 0)
  assert.equal(images.length, 0)
  shortcut()
  assert.equal(frames.size, 1)
  burst()
  assert.equal(frames.size, 1)
  assert.equal(canvas.width, win.innerWidth)
  for (let i = 0; i < 200 && frames.size; i++) {
    const [[key, draw]] = frames
    frames.delete(key)
    draw()
  }
  assert.equal(frames.size, 0)
  win.dispatchEvent(new win.Event('resize'))
  assert.equal(canvas.width, 0)
  burst()
  assert.equal(frames.size, 1)
  assert.equal(contexts(), 1)
  app.unmount()
  shortcut()
  burst()
  assert.equal(frames.size, 0)
})

test('late holiday artwork cannot restart an unmounted canvas', async () => {
  const { app, burst, images, frames } = mount()
  burst('artwork')
  assert.equal(images.length, 1)
  app.unmount()
  images[0].onload()
  await new Promise((resolve) => setImmediate(resolve))
  assert.equal(frames.size, 0)
})
