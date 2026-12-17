import { priority } from '@/utils/ui/remix-priority'
import metadata from '@iconify-json/ri/metadata.json'
import tags from '../../../../../vendor/remix-icon/tags.json'

export const categories: Record<keyof typeof metadata.categories, string> = {
  Arrows: '箭头',
  Buildings: '建筑',
  Business: '商务',
  Communication: '沟通',
  Design: '设计',
  Development: '开发',
  Device: '设备',
  Document: '文档',
  Editor: '编辑器',
  Finance: '财务',
  Food: '餐饮',
  'Game & Sports': '游戏运动',
  'Health & Medical': '医疗',
  Logos: '品牌',
  Map: '地图',
  Media: '媒体',
  Others: '其他',
  System: '系统',
  'User & Faces': '用户表情',
  Weather: '天气'
}
export type Category = keyof typeof categories
export type Style = 'all' | 'line' | 'fill'

const business = new Map<string, string[]>()
for (const [keywords, bases] of Object.entries({
  '账号 账户 account': 'user account',
  '权限 permission': 'shield key lock',
  '角色 role': 'admin team shield-user',
  '组织 organization': 'organization node-tree team',
  '菜单 menu': 'menu apps layout',
  '仪表盘 dashboard': 'dashboard pie-chart',
  '日志 log audit': 'file-list history',
  '存储 storage': 'database hard-drive cloud',
  '邮箱 邮件 email': 'mail',
  用户: 'user',
  设置: 'settings',
  文件: 'file folder',
  '安全 security': 'shield lock',
  '模版 模板 template': 'file'
})) {
  for (const keyword of keywords.split(' ')) business.set(keyword, bases.split(' '))
}

const normalize = (text: string) => text.toLowerCase().trim().replace(/[ _]+/g, '-')
export const catalog = (Object.keys(categories) as Category[])
  .flatMap((category) => {
    const labels: Record<string, string> = tags[category]
    return metadata.categories[category].map((name) => {
      const base = name.replace(/-(line|fill)$/, '')
      return {
        id: `ri:${name}`,
        name,
        base,
        category,
        style: name.endsWith('-fill') ? 'fill' : name.endsWith('-line') ? 'line' : '',
        tags: normalize(labels[base]),
        group: normalize(`${category},${categories[category]}`)
      }
    })
  })
  .sort(
    (a, b) =>
      Number(a.style === 'fill') - Number(b.style === 'fill') ||
      (priority.get(a.base) ?? Infinity) - (priority.get(b.base) ?? Infinity) ||
      a.name.localeCompare(b.name, 'en')
  )

export type Entry = (typeof catalog)[number]

export function search(entries: Entry[], keyword: string, category: Category | '', style: Style) {
  const query = normalize(keyword).replace(/^ri[:-]/, '')
  const aliases = business.get(query) ?? []
  const ranks: Entry[][] = Array.from({ length: 7 }, () => [])
  for (const entry of entries) {
    if (category && entry.category !== category) continue
    if (style !== 'all' && entry.style !== style) continue
    const { name, base } = entry
    if (!query || name === query) ranks[0].push(entry)
    else if (base === query) ranks[1].push(entry)
    else if (aliases.some((alias) => base === alias || base.startsWith(alias + '-')))
      ranks[2].push(entry)
    else if (name.startsWith(query)) ranks[3].push(entry)
    else if (name.includes(query)) ranks[4].push(entry)
    else if (entry.tags.includes(query)) ranks[5].push(entry)
    else if (entry.group.includes(query)) ranks[6].push(entry)
  }
  return ranks.flat()
}
