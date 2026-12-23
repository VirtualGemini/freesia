import assert from 'node:assert/strict'
import { test } from 'node:test'
import { changedTitles, menuEditPatch, menuErrorKey, menuNodeType } from './menu-node.ts'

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

test('title edits omit inferred button identity and unrelated menu defaults', () => {
  const button = {
    menuType: 'button',
    name: 'demo_1',
    parentId: '1',
    authMark: 'demo',
    title: '查看',
    titleI18n: { en: 'View' }
  }
  assert.deepEqual(menuEditPatch({ ...button, titleI18n: { en: 'Show' } }, button), {
    titleI18n: { en: 'Show' }
  })
  assert.deepEqual(
    menuEditPatch({ ...button, name: 'read_2', parentId: '2', authMark: 'read' }, button),
    { authMark: 'read' }
  )
  const menu = { menuType: 'menu', name: 'Sample', title: '默认', sort: 3, icon: 'ri:home-line' }
  assert.deepEqual(menuEditPatch({ ...menu, sort: 2, icon: null }, menu), { sort: 2, icon: null })
  assert.deepEqual(menuEditPatch({ ...menu, title: '新名称' }, menu), { title: '新名称' })
  assert.deepEqual(menuEditPatch(menu, menu), {})
})
