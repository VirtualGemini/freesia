import assert from 'node:assert/strict'
import { test } from 'node:test'
import { changedTitles, menuErrorKey, menuNodeType } from './menu-node.ts'

const button = { meta: { title: 'Edit', isAuthButton: true } }
const page = { meta: { title: 'Accounts' }, path: 'account', component: '/system/account' }

test('button rows never turn the page that owns them into a directory', () => {
  assert.equal(menuNodeType(button), 'button')
  assert.equal(menuNodeType({ ...button, parentId: 'page' }), 'button')
  assert.equal(menuNodeType({ ...page, parentId: 'system', children: [button] }), 'menu')
  assert.equal(menuNodeType({ ...page, meta: { authList: [button] } }), 'menu')
})

test('empty and nested directories retain their type independently of depth', () => {
  const folder = { path: '/system', component: null, meta: { title: 'System' } }
  assert.equal(menuNodeType(folder), 'directory')
  assert.equal(menuNodeType({ ...folder, component: '/index/index', children: [] }), 'directory')
  assert.equal(
    menuNodeType({ ...folder, parentId: 'admin', children: [page, button] }),
    'directory'
  )
  assert.equal(
    menuNodeType({ ...folder, redirect: '/system/account', children: [page] }),
    'directory'
  )
})

test('links, embedded pages and redirect-only destinations are menus', () => {
  for (const isIframe of [true, false]) {
    assert.equal(menuNodeType({ meta: { link: 'https://example.com', isIframe } }), 'menu')
  }
  assert.equal(menuNodeType({ meta: {}, redirect: '/system/account' }), 'menu')
})

test('only replace known menu errors, keeping ambiguous or uncertain write messages intact', () => {
  assert.equal(menuErrorKey(10012, 'button'), 'duplicateButton')
  assert.equal(menuErrorKey(10012, 'menu'), 'duplicateRoute')
  assert.equal(menuErrorKey(10013, 'directory'), 'hasChildren')
  assert.equal(menuErrorKey(10014, 'menu'), 'invalidParent')
  for (const code of [10015, 10016, 408, 403, 503]) {
    assert.equal(menuErrorKey(code, 'directory'), undefined)
  }
})

test('only edited languages are sent, including explicit removal', () => {
  assert.deepEqual(changedTitles({ zh: '名称', en: '  ' }, { zh: '名称', en: 'Name' }), { en: '' })
  assert.deepEqual(changedTitles({ en: ' Name ' }), { en: 'Name' })
  assert.deepEqual(changedTitles({}, { zh: '名称' }), {})
})
