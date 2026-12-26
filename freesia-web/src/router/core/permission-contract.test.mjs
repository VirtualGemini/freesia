import assert from 'node:assert/strict'
import { globSync, readFileSync } from 'node:fs'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import ts from 'typescript'
import { compileTemplate, parse } from 'vue/compiler-sfc'
import { routeModules } from '../modules/index.ts'
import { logPermissions } from '../../views/system/log/constants.ts'

// PostgreSQL verifies this fixture against the menus installed in both languages.
// It is never imported into either application at runtime.
const contract = new URL(
  '../../../../freesia-admin/freesia-system/src/test/resources/permission-contract.txt',
  import.meta.url
)
const pages = new Map()
for (const line of readFileSync(contract, 'utf8').trim().split(/\r?\n/)) {
  const [component, prefix, ...actions] = line.split(' ')
  pages.set(
    component,
    actions.map((action) => prefix + ':' + action)
  )
}
const buttons = new Set([...pages.values()].flat())
const root = fileURLToPath(new URL('../../', import.meta.url))

function references(filename, source) {
  const found = new Set()
  function scan(code) {
    const file = ts.createSourceFile(filename, code, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS)
    function visit(node) {
      if (
        ts.isCallExpression(node) &&
        /^(hasAuth|canAccess|canAct)$/.test(node.expression.name?.text ?? node.expression.text)
      ) {
        const [argument] = node.arguments
        if (argument && ts.isStringLiteralLike(argument)) {
          assert.ok(buttons.has(argument.text), filename + ': unknown button ' + argument.text)
        }
      }
      if (ts.isStringLiteralLike(node) && /^(system|settings):/.test(node.text)) {
        const { line } = file.getLineAndCharacterOfPosition(node.getStart())
        assert.ok(
          buttons.has(node.text),
          filename + ':' + (line + 1) + ' unknown button ' + node.text
        )
        found.add(node.text)
      }
      if (ts.isTemplateExpression(node) && /^(system|settings):/.test(node.head.text)) {
        assert.fail(filename + ': use explicit permission codes instead of ' + node.getText())
      }
      ts.forEachChild(node, visit)
    }
    visit(file)
  }
  if (filename.endsWith('.vue')) {
    const { descriptor, errors } = parse(source, { filename })
    assert.deepEqual(errors, [], filename)
    for (const script of [descriptor.script, descriptor.scriptSetup]) {
      if (script) scan(script.content)
    }
    if (descriptor.template) {
      const result = compileTemplate({
        filename,
        id: 'permissions',
        source: descriptor.template.content,
        compilerOptions: { expressionPlugins: ['typescript'] }
      })
      assert.deepEqual(result.errors, [], filename)
      scan(result.code)
    }
  } else scan(source)
  return found
}

test('every installed action is referenced by its own page, not just another menu or test', () => {
  const byPage = new Map([...pages.keys()].map((component) => [component, new Set()]))
  for (const filename of globSync('**/*.{vue,ts,tsx}', { cwd: root })) {
    if (/(__tests__\/|\.test\.|\.spec\.|\.d\.ts$|^router\/modules\/)/.test(filename)) continue
    const source = readFileSync(root + filename, 'utf8')
    if (!/(system|settings):|hasAuth|canAccess|canAct/.test(source)) continue
    const codes = references(filename, source)
    for (const [component, used] of byPage) {
      if (filename.startsWith('views' + component + '/')) {
        for (const code of codes) used.add(code)
      }
    }
  }
  // The three log pages pass a kind to the shared table, not a local set of grants.
  for (const [kind, permissions] of Object.entries(logPermissions)) {
    const component = '/system/log/' + kind
    const filename = 'views' + component + '/index.vue'
    const { descriptor } = parse(readFileSync(root + filename, 'utf8'), { filename })
    const table = descriptor.template.ast.children.find((node) => node.tag === 'LogTable')
    assert.equal(table?.props.find((prop) => prop.name === 'kind')?.value?.content, kind, component)
    assert.deepEqual(permissions, {
      query: 'system:log:' + kind + ':query',
      archive: 'system:log:' + kind + ':archive'
    })
    for (const code of Object.values(permissions)) byPage.get(component).add(code)
  }
  for (const [component, expected] of pages) {
    for (const code of expected) {
      assert.ok(byPage.get(component).has(code), component + ' no longer references ' + code)
    }
  }
})

test('optional frontend-mode menu declarations cannot invent or borrow button grants', () => {
  function check(route) {
    for (const button of route.meta.authList ?? []) {
      assert.ok(
        pages.get(route.component)?.includes(button.authMark),
        route.component + ': ' + button.authMark
      )
    }
    route.children?.forEach(check)
  }
  routeModules.forEach(check)
})

test('permission checks ignore comments and reject stale, unknown and dynamic codes', () => {
  const source = [
    '<template><button v-if="hasAuth(\'system:role:query\')" /></template>',
    '<script setup lang="ts">// hasAuth("system:role:members")',
    "const row = { auth: 'system:role:status' }",
    '</script>'
  ].join('\n')
  const scan = (value) => references('role.vue', value)
  assert.deepEqual(scan(source), new Set(['system:role:query', 'system:role:status']))
  assert.throws(
    () => scan(source.replace(':query', ':members')),
    /unknown button system:role:members/
  )
  assert.throws(() => scan(source.replace(':status', ':typo')), /unknown button system:role:typo/)
  assert.throws(
    () => scan(source.replace("'system:role:status'", '`system:role:${action}`')),
    /explicit permission/
  )
})
