import request from '@/utils/http'
import type { BrandValues } from '@/config/product'

export interface BrandSnapshot {
  revision: number
  values: BrandValues
}
const url = '/api/settings/brand'
export const fetchBrand = () => request.get<BrandSnapshot>({ url })
export const saveBrand = (revision: number, fields: BrandValues, images: BrandValues) =>
  request.put<BrandSnapshot>({ url, data: { revision, fields, images } })
