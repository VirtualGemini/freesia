import cities from '../locales/langs/time-zones.zh.json'
import { timeZoneOptions } from './time'

const regions: Record<string, string> = {
  Asia: '亚洲',
  Europe: '欧洲',
  America: '美洲',
  Africa: '非洲',
  Australia: '澳大利亚',
  Pacific: '太平洋',
  Atlantic: '大西洋',
  Indian: '印度洋',
  Arctic: '北极',
  Antarctica: '南极洲'
}

// Some browsers enumerate older IANA links. Localize by location, but save the original ID.
const aliases: Record<string, string> = {
  'Africa/Asmera': 'Africa/Asmara',
  'America/Buenos_Aires': 'America/Argentina/Buenos_Aires',
  'America/Catamarca': 'America/Argentina/Catamarca',
  'America/Coral_Harbour': 'America/Atikokan',
  'America/Cordoba': 'America/Argentina/Cordoba',
  'America/Godthab': 'America/Nuuk',
  'America/Indianapolis': 'America/Indiana/Indianapolis',
  'America/Jujuy': 'America/Argentina/Jujuy',
  'America/Louisville': 'America/Kentucky/Louisville',
  'America/Mendoza': 'America/Argentina/Mendoza',
  'Asia/Calcutta': 'Asia/Kolkata',
  'Asia/Katmandu': 'Asia/Kathmandu',
  'Asia/Rangoon': 'Asia/Yangon',
  'Asia/Saigon': 'Asia/Ho_Chi_Minh',
  'Atlantic/Faeroe': 'Atlantic/Faroe',
  'Europe/Kiev': 'Europe/Kyiv',
  'Pacific/Enderbury': 'Pacific/Kanton',
  'Pacific/Ponape': 'Pacific/Pohnpei',
  'Pacific/Truk': 'Pacific/Chuuk'
}

const cityNames: Record<string, string> = cities
const oceans: Record<string, string> = {
  Indian: 'Indian Ocean',
  Atlantic: 'Atlantic Ocean',
  Pacific: 'Pacific Ocean'
}

export function zoneLabel(zone: string, locale: string) {
  const id = aliases[zone] ?? zone
  if (locale === 'zh' && cityNames[id]) return cityNames[id]
  return id.slice(id.lastIndexOf('/') + 1).replaceAll('_', ' ')
}

export function zoneOffset(timeZone: string, instant: Date) {
  try {
    const parts = new Intl.DateTimeFormat('en', {
      timeZone,
      timeZoneName: 'longOffset'
    }).formatToParts(instant)
    const offset = parts.find((part) => part.type === 'timeZoneName')?.value
    return offset === 'GMT' ? 'UTC+00:00' : offset?.replace('GMT', 'UTC')
  } catch (error) {
    if (!(error instanceof RangeError)) throw error
    // A saved zone or fallback entry may be newer than the browser's time zone database.
    return undefined
  }
}

export function timeZoneGroups(selected: string | null, locale: string) {
  const ids = timeZoneOptions()
  if (typeof Intl.supportedValuesOf !== 'function') ids.push(...Object.keys(cities))
  const zones = new Map(ids.map((id) => [aliases[id] ?? id, id]))
  if (selected) zones.set(aliases[selected] ?? selected, selected)
  const groups = new Map<string, { value: string; label: string }[]>()
  for (const [location, value] of zones) {
    const area = location.split('/')[0]
    if (!regions[area]) continue
    const children = groups.get(area) ?? []
    children.push({ value, label: zoneLabel(location, locale) })
    groups.set(area, children)
  }
  const collator = new Intl.Collator(locale)
  return Object.keys(regions).flatMap((area) => {
    const children = groups.get(area)
    if (!children) return []
    return [
      {
        value: area,
        label: locale === 'zh' ? regions[area] : (oceans[area] ?? area),
        children: children.sort((a, b) => collator.compare(a.label, b.label))
      }
    ]
  })
}
