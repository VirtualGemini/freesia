import { defaults, type BrandValues } from '@/config/product'
import { freesiaViolet, themePresets } from '@/config/modules/themeColors'

export const sections = {
  basic: {
    text: ['product', 'system', 'description', 'title', 'meta', 'introduction'],
    inputs: ['website', 'repository', 'docs'],
    images: [],
    switches: [],
    colors: []
  },
  identity: {
    text: [],
    inputs: [],
    images: ['logo', 'darkLogo', 'favicon'],
    switches: [],
    colors: ['lightColor', 'darkColor']
  },
  login: {
    text: ['headline', 'subtitle'],
    inputs: [],
    images: ['illustration', 'darkIllustration'],
    switches: ['showIllustration', 'showDecorations'],
    colors: []
  },
  footer: {
    text: [],
    inputs: ['copyright', 'year', 'copyrightUrl', 'icp', 'police'],
    images: [],
    switches: ['showFooter'],
    colors: []
  }
}
export const colors: BrandValues = {
  lightColor: freesiaViolet,
  darkColor: themePresets[freesiaViolet].dark
}

const groups = Object.values(sections)
const localized = groups.flatMap((page) => page.text)
const images = groups.flatMap((page) => page.images)
const fields = [
  ...localized.flatMap((key) => [key, key + 'Zh', key + 'En']),
  ...groups.flatMap((page) => [...page.inputs, ...page.switches, ...page.colors])
]

export function draftFrom(values: BrandValues) {
  const result: BrandValues = {}
  for (const key of [...fields, ...images]) result[key] = values[key] ?? initial(key)
  // Preserve the fallback from older settings in each language without
  // promoting an edit in one language to the other language.
  for (const key of localized) {
    for (const suffix of ['Zh', 'En']) result[key + suffix] ||= result[key]
    result[key] = ''
  }
  return result
}

export function changes(draft: BrandValues, baseline: BrandValues, previous: BrandValues) {
  const patch: BrandValues = {}
  const uploads: BrandValues = {}
  for (const key of fields) {
    const value = draft[key].trim()
    if (value !== baseline[key]) patch[key] = value
  }
  for (const key of localized) {
    if (!previous[key] || !(key + 'Zh' in patch || key + 'En' in patch)) continue
    patch[key] = ''
    for (const suffix of ['Zh', 'En']) patch[key + suffix] = draft[key + suffix].trim()
  }
  for (const key of images) {
    if (draft[key] !== baseline[key]) uploads[key] = draft[key].split(',')[1] ?? ''
  }
  return Object.keys(patch).length || Object.keys(uploads).length
    ? { fields: patch, images: uploads }
    : undefined
}

function initial(key: string) {
  return ['repository', 'docs', 'showFooter', 'showIllustration', 'showDecorations'].includes(key)
    ? defaults[key]
    : ''
}

export function valid(key: string, value: string) {
  if (!value) return true
  if (key === 'year') return /^[12]\d{3}$/.test(value) && Number(value) <= new Date().getFullYear()
  if (['website', 'repository', 'docs', 'copyrightUrl'].includes(key)) {
    try {
      const link = new URL(value)
      return /^https?:\/\//i.test(value) && !link.username && !link.password && !/\s/.test(value)
    } catch {
      return false
    }
  }
  return !(key.startsWith('product') && value.includes(':')) && !/[{}]{2}/.test(value)
}
