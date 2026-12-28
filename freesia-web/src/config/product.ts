import { ref, shallowRef } from 'vue'

export type BrandValues = Record<string, string>
export const published = shallowRef<BrandValues>({})
export const brandLanguage = ref('zh')
export const defaultLogo = (dark: boolean) =>
  `${import.meta.env.BASE_URL}brand/freesia-mark.svg${dark ? '#dark' : ''}`
export const defaults: BrandValues = {
  product: 'Freesia',
  system: 'Freesia Admin',
  repository:
    import.meta.env.VITE_PRODUCT_REPOSITORY_URL || 'https://github.com/VirtualGemini/freesia',
  docs: import.meta.env.VITE_PRODUCT_DOCS_URL || '',
  showSubtitle: 'true',
  showDecorations: 'true',
  showFooter: 'false'
}

export function brandText(
  key: string,
  values = published.value,
  lang = brandLanguage.value,
  fallback = ''
): string {
  return (
    values[key + (lang === 'en' ? 'En' : 'Zh')] || values[key] || fallback || defaults[key] || ''
  )
}

export function loginTitle(values = published.value, language = brandLanguage.value) {
  return (
    brandText('headline', values, language).trim() ||
    brandText('system', values, language).trim() ||
    defaults.system
  )
}

export function brandLink(key: string, values = published.value) {
  const url = values[key] ?? defaults[key] ?? ''
  try {
    const parsed = new URL(url)
    if (/^https?:$/.test(parsed.protocol) && !parsed.username && !parsed.password) return url
  } catch {
    /* Missing and invalid links are hidden. */
  }
  return ''
}

export function brandImage(slot: 'logo' | 'favicon', dark: boolean, values = published.value) {
  const night = dark && slot === 'logo' ? values.darkLogo : ''
  const id = night || values[slot]
  if (id?.startsWith('data:image/png;base64,')) return id
  if (/^[0-9a-f-]{36}$/i.test(id)) return `/api/brand/images/${id}`
  return slot === 'logo' ? defaultLogo(dark) : ''
}

// A browser tab has one identity, independent of the app's active theme.
export function brandFavicon(values = published.value) {
  return brandImage('favicon', false, values) || brandImage('logo', false, values)
}

export const product = {
  get name() {
    return brandText('product')
  },
  get adminName() {
    return brandText('system')
  },
  get description() {
    return brandText(
      'description',
      published.value,
      brandLanguage.value,
      brandLanguage.value === 'en'
        ? 'Clearer management, easier work.'
        : '让管理更清晰，让工作更从容。'
    )
  },
  get logo() {
    return brandImage('logo', false)
  }
}

// Bootstrap before router guards and first paint. Do not require or refresh a session.
export async function loadBrand() {
  try {
    const response = await fetch('/api/brand', {
      signal: AbortSignal.timeout(2500),
      cache: 'no-store'
    })
    if (!response.ok) return
    const { data, code } = await response.json()
    if (
      code === 200 &&
      data?.values &&
      !Array.isArray(data.values) &&
      typeof data.values === 'object' &&
      Object.values(data.values).every((v) => typeof v === 'string')
    ) {
      published.value = data.values
    }
  } catch {
    /* Built-in branding also works offline. */
  }
}
