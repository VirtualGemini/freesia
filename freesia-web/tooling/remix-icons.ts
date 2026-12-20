import { icons } from '@iconify-json/ri'
import { readFileSync, readdirSync } from 'node:fs'
import { join } from 'node:path'
import { priority } from '../src/utils/ui/remix-priority'
import type { Plugin } from 'vite'

const id = 'virtual:freesia-remix-icons'

// Keep static UI icons together. New menu values still work without rebuilding the app.
function appIcons(root: string) {
  const names = new Set<string>()
  for (const file of readdirSync(root, { recursive: true, encoding: 'utf8' })) {
    if (!/\.(vue|tsx?)$/.test(file) || file.endsWith('.d.ts')) continue
    const source = readFileSync(join(root, file), 'utf8')
    for (const match of source.matchAll(/\bri:([a-z0-9-]+)/g)) names.add(match[1])
  }
  return names
}

export function splitIcons(common: Set<string>) {
  const entries = { ...icons.icons }
  for (const [name, alias] of Object.entries(icons.aliases ?? {})) {
    entries[name] = entries[alias.parent]
  }
  const names = Object.keys(entries).sort()
  const collection = (keys: string[]) => ({
    prefix: icons.prefix,
    width: icons.width,
    height: icons.height,
    icons: Object.fromEntries(keys.map((name) => [name, entries[name]]))
  })
  // Load both styles together so the first style switch can reuse the visible grid’s icons.
  const featured = [...priority.keys()]
    .flatMap((base) => [`${base}-line`, `${base}-fill`])
    .filter((name) => entries[name] && !common.has(name))
  const rest = names.filter((name) => !common.has(name) && !featured.includes(name))
  const chunks = []
  // Sorted ranges keep the runtime lookup small and adjacent grid results in the same chunk.
  for (let i = 0; i < rest.length; i += 200) {
    const range = rest.slice(i, i + 200)
    chunks.push({
      last: range[range.length - 1],
      data: collection(i === 0 ? [...featured, ...range] : range)
    })
  }
  return { common: collection(names.filter((name) => common.has(name))), chunks, featured }
}

export function remixIcons(root: string): Plugin {
  const { common, chunks, featured } = splitIcons(appIcons(join(root, 'src')))
  const modules = new Map<string, string>()
  const loaders = chunks.map(({ last, data }, i) => {
    const key = `${id}/ri-${i}`
    modules.set(key, `export default ${JSON.stringify(data)}`)
    return `{ last: ${JSON.stringify(last)}, load: () => import('${key}') }`
  })
  modules.set(
    id,
    `export const common = ${JSON.stringify(common)}; export const featured = new Set(${JSON.stringify(featured)}); export const chunks = [${loaders.join(',')}]`
  )
  return {
    name: 'freesia-remix-icons',
    resolveId(source) {
      if (modules.has(source)) return `\0${source}`
    },
    load(source) {
      if (source.startsWith(`\0${id}`)) return modules.get(source.slice(1))
    }
  }
}
