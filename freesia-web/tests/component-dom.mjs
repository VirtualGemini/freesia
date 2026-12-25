import { after } from 'node:test'
import { JSDOM } from 'jsdom'

// Install before requiring Vue: runtime-dom captures document when the module loads.
export function installComponentDom({ html = '', visual = false, globals = [] } = {}) {
  const { window } = new JSDOM(html, { url: 'https://app.invalid/', pretendToBeVisual: visual })
  const keys = ['window', 'document', 'Node', 'Element', 'SVGElement', 'HTMLElement', ...globals]
  const previous = new Map()
  for (const key of keys) {
    previous.set(key, Object.getOwnPropertyDescriptor(globalThis, key))
    Object.defineProperty(globalThis, key, { configurable: true, value: window[key] })
  }
  after(() => {
    window.close()
    for (const [key, descriptor] of previous) {
      if (descriptor) Object.defineProperty(globalThis, key, descriptor)
      else delete globalThis[key]
    }
  })
  return window
}
