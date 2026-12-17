import { addCollection, setCustomIconsLoader, type IconifyJSON } from '@iconify/vue'
import { common, chunks, featured } from 'virtual:freesia-remix-icons'

// Register before mounting, independently of the picker. Never fall back to the public API.
addCollection(common)
setCustomIconsLoader(async (names) => {
  const needed = new Set(
    names.map((name) => (featured.has(name) ? chunks[0] : chunks.find(({ last }) => name <= last)))
  )
  const icons: IconifyJSON['icons'] = {}
  await Promise.all(
    Array.from(needed, async (chunk) => {
      if (chunk) Object.assign(icons, (await chunk.load()).default.icons)
    })
  )
  return { prefix: 'ri', width: common.width, height: common.height, icons }
}, 'ri')
