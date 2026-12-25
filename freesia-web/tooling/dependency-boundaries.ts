import { normalizePath, type Plugin, type Rollup } from 'vite'

type Graph = Map<string, Set<string>>

/** Use resolved static imports, including Vue's transformed scripts and injected imports.
 * Type-only references, lazy routes, styles and dependencies outside src aren't runtime edges.
 */
export function dependencyBoundaries(root: string): Plugin {
  const prefix = normalizePath(root) + '/'
  function source(id: string) {
    const path = normalizePath(id).split('?')[0]
    if (!path.startsWith(prefix + 'src/') || !/\.(?:[cm]?[jt]sx?|vue)$/.test(path)) return
    return path.slice(prefix.length)
  }
  return {
    name: 'freesia:dependency-boundaries',
    apply: 'build',
    generateBundle(_, bundle) {
      const graph: Graph = new Map()
      for (const id of this.getModuleIds()) {
        const from = source(id)
        if (!from) continue
        const edges = graph.get(from) ?? new Set<string>()
        graph.set(from, edges)
        for (const target of this.getModuleInfo(id)?.importedIds ?? []) {
          const to = source(target)
          // A compiled SFC and its own virtual script/template form one source module.
          if (to && (to !== from || id === target)) edges.add(to)
        }
      }
      checkGraph(graph)
      checkStartupChunks(bundle)
    }
  }
}

function checkGraph(graph: Graph) {
  const complete = new Set<string>()
  const path: string[] = []
  function visit(node: string) {
    if (complete.has(node)) return
    const cycle = path.indexOf(node)
    if (cycle >= 0)
      throw new Error('Static dependency cycle: ' + [...path.slice(cycle), node].join(' -> '))
    path.push(node)
    for (const next of graph.get(node) ?? []) visit(next)
    path.pop()
    complete.add(node)
  }
  for (const node of graph.keys()) visit(node)

  for (const [layer, forbidden] of [
    [/^src\/(api|locales|utils\/http)\//, /^src\/(store|router|components|views)\//],
    [/^src\/store\//, /^src\/(router|components|views)\//]
  ]) {
    const seen = new Set<string>()
    function follow(node: string) {
      if (seen.has(node)) return
      seen.add(node)
      path.push(node)
      if (forbidden.test(node)) throw new Error('Forbidden dependency: ' + path.join(' -> '))
      for (const next of graph.get(node) ?? []) follow(next)
      path.pop()
    }
    for (const node of graph.keys()) if (layer.test(node)) follow(node)
  }
}

// Check emitted static imports, not chunk names or byte thresholds. Chart routes and
// the highlighter's dynamic import are deliberately outside these startup paths.
function checkStartupChunks(bundle: Rollup.OutputBundle) {
  const visited = new Set<string>()
  function visit(name: string, path: string[]) {
    const chunk = bundle[name]
    if (chunk?.type !== 'chunk' || visited.has(name)) return
    visited.add(name)
    const chain = [...path, name]
    for (const id of chunk.moduleIds) {
      const match = normalizePath(id).match(/\/node_modules\/(highlight\.js|echarts)\//)
      if (match)
        throw new Error('Unexpected startup dependency: ' + [...chain, match[1]].join(' -> '))
    }
    for (const dependency of chunk.imports) visit(dependency, chain)
  }
  for (const chunk of Object.values(bundle)) {
    if (chunk.type !== 'chunk') continue
    const view = chunk.moduleIds.find((id) =>
      /\/src\/views\/(index|auth\/login|system\/account(?:-center)?)\/index\.vue$/.test(
        normalizePath(id)
      )
    )
    if (chunk.isEntry || view) visit(chunk.fileName, [view ?? 'entry'])
  }
}
