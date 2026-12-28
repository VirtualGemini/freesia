import { defaults, type BrandValues } from '@/config/product'
import { freesiaViolet, themePresets } from '@/config/modules/themeColors'

export const tabs = {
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
    text: ['copyright'],
    inputs: ['year', 'copyrightUrl', 'icp', 'police'],
    images: [],
    switches: ['showFooter'],
    colors: []
  }
}
export type Section = keyof typeof tabs
export const colors: BrandValues = {
  lightColor: freesiaViolet,
  darkColor: themePresets[freesiaViolet].dark
}

export function sectionFields(section: Section) {
  const { text, inputs, switches, colors } = tabs[section]
  return [
    ...text.flatMap((key) => [key, key + 'Zh', key + 'En']),
    ...inputs,
    ...switches,
    ...colors
  ]
}

export function initial(key: string) {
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
