declare module 'virtual:freesia-remix-icons' {
  import type { IconifyJSON } from '@iconify/vue'
  export const common: IconifyJSON
  export const featured: Set<string>
  export const chunks: { last: string; load: () => Promise<{ default: IconifyJSON }> }[]
}
