import assert from 'node:assert/strict'
import { test } from 'node:test'
import { installComponentDom } from '../../tests/component-dom.mjs'

installComponentDom({ globals: ['localStorage', 'sessionStorage'] })
globalThis.__APP_VERSION__ = 'test'

test('requests follow the live locale without starting the router or account store', async () => {
  localStorage.setItem(
    'freesia-admin-vold-user',
    JSON.stringify({ language: 'en', token: 'discard' })
  )
  const { default: i18n, currentLanguage } = await import('./index.ts')
  assert.equal(currentLanguage(), 'en')
  for (const version of ['old', 'test']) {
    assert.deepEqual(JSON.parse(localStorage.getItem(`freesia-admin-v${version}-user`)), {
      language: 'en'
    })
  }
  i18n.global.locale.value = 'zh'
  assert.equal(currentLanguage(), 'zh')
})

test('invalid preferences and legacy account snapshots cannot supply a locale', async () => {
  localStorage.clear()
  localStorage.setItem('freesia-admin-vtest-user', '{"language":"invalid"}')
  localStorage.setItem('freesia-admin-vold', '{"user":{"language":"en"}}')
  const { currentLanguage } = await import('./index.ts?invalid')
  assert.equal(currentLanguage(), 'zh')
  assert.equal(localStorage.getItem('freesia-admin-vold'), null)
})
