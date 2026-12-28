import type { BrandValues } from '@/config/product'

/** Preview controls never write the signed-in user's preferences. */
export interface LoginPreview {
  values: BrandValues
  dark: boolean
  language: string
  color: string
  toggleTheme: () => void
  changeLanguage: (language: string) => void
  changeColor: (color: string) => void
}
