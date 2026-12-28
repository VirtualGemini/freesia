import { brandLink } from '@/config/product'

export const WEB_LINKS = {
  get GITHUB() {
    return brandLink('repository')
  },
  get DOCS() {
    return brandLink('docs')
  }
}
