import type { AppRouteRecord } from '@/types/router'

export type MenuNodeType = 'menu' | 'directory' | 'button'

// Managed routes use the same wire type for a page and a layout. Button children
// are expanded for display and must not turn the page into a directory.
export function menuNodeType(row: AppRouteRecord): MenuNodeType {
  if (row.meta.isAuthButton) return 'button'
  if (row.meta.link) return 'menu'
  if (row.children?.some((child) => !child.meta.isAuthButton)) return 'directory'
  if (!row.redirect && (!row.component || row.component === '/index/index')) return 'directory'
  return 'menu'
}

export const nodeTag = { menu: 'primary', directory: 'info', button: 'danger' } as const

export function menuErrorKey(code: number, type: MenuNodeType) {
  switch (code) {
    case 10012:
      return type === 'button' ? 'duplicateButton' : 'duplicateRoute'
    case 10013:
      return 'hasChildren'
    case 10014:
      return 'invalidParent'
    default:
      // Route validation and permission binding share codes with other failures.
      // Preserve the server's specific explanation for those cases.
      return undefined
  }
}

// Submit only edited languages so an unrelated save cannot overwrite another translation.
export function changedTitles(
  draft: Record<string, string>,
  original: Record<string, string> = {}
) {
  return Object.fromEntries(
    Object.entries(draft)
      .map(([lang, title]) => [lang, title.trim()])
      .filter(([lang, title]) => title !== (original[lang] ?? ''))
  )
}
