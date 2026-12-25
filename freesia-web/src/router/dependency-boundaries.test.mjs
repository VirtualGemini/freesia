import assert from 'node:assert/strict'
import { test } from 'node:test'
import { dependencyBoundaries } from '../../tooling/dependency-boundaries.ts'

function check(modules, bundle = {}) {
  const ids = (paths) => paths.map((name) => '/app/src/' + name)
  dependencyBoundaries('/app').generateBundle.call(
    {
      getModuleIds: () => ids(Object.keys(modules)),
      getModuleInfo: (id) => ({ importedIds: ids(modules[id.slice('/app/src/'.length)] ?? []) })
    },
    {},
    bundle
  )
}

test('the build rejects cycles through compiled Vue scripts and utility barrels', () => {
  const script = 'views/page.vue?vue&type=script&setup=true&lang.ts'
  const graph = {
    'views/page.vue': [script, 'views/page.vue?vue&type=style'],
    [script]: ['utils/index.ts'],
    'utils/index.ts': ['helpers.js'],
    'helpers.js': []
  }
  check(graph)
  graph['helpers.js'].push('views/page.vue')
  assert.throws(
    () => check(graph),
    /Static dependency cycle: src\/views\/page.vue -> src\/utils\/index.ts -> src\/helpers.js -> src\/views\/page.vue/
  )
  assert.throws(() => check({ 'x.ts': ['x.ts'] }), /Static dependency cycle/)
})

test('a re-export cannot hide upward dependencies, even without a cycle', () => {
  for (const [from, to] of [
    ['api/auth.ts', 'store/user.ts'],
    ['locales/index.ts', 'components/Label.vue'],
    ['utils/http/index.ts', 'views/page.vue'],
    ['store/menu.ts', 'router/guards/beforeEach.ts']
  ]) {
    assert.throws(() => check({ [from]: ['utils/index.ts'], 'utils/index.ts': [to] }), {
      message: 'Forbidden dependency: src/' + from + ' -> src/utils/index.ts -> src/' + to
    })
  }
  check({ 'views/index.vue': ['store/user.ts'], 'store/user.ts': ['api/auth.ts'] })
})

test('startup imports keep optional libraries behind their feature boundaries', () => {
  const chunk = (fileName, id, imports = []) => ({
    type: 'chunk',
    fileName,
    moduleIds: [id],
    imports
  })
  const bundle = {
    main: {
      ...chunk('main', '/app/src/main.ts'),
      isEntry: true,
      dynamicImports: ['code', 'dashboard']
    },
    account: chunk('account', '/app/src/views/system/account-center/index.vue', ['drag']),
    drag: chunk('drag', '/app/src/hooks/core/useHorizontalDragScroll.ts'),
    dashboard: chunk('dashboard', '/app/src/views/dashboard/console/index.vue', ['charts']),
    charts: chunk('charts', '/app/node_modules/.pnpm/echarts@6/node_modules/echarts/core.js'),
    code: chunk('code', '/app/node_modules/highlight.js/lib/core.js')
  }
  check({}, bundle)
  bundle.main.imports.push('code')
  assert.throws(() => check({}, bundle), /entry -> main -> code -> highlight\.js/)
  bundle.main.imports.pop()
  bundle.drag.imports.push('charts')
  assert.throws(() => check({}, bundle), /account -> drag -> charts -> echarts/)
})
