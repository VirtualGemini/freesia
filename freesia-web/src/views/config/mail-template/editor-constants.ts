/**
 * 邮件编辑器本地配置。
 *
 * 仅包含前端编辑器自身的 block 定义与 HTML/变量替换工具；
 * 所有可由后端返回的模板元数据（类型、语言、变量、预览样例）均不在此硬编码。
 */

import {
  attr,
  originalAttributes,
  originalRange,
  ambiguousLayout,
  declarations,
  definitionHtml,
  escapeHtml as escapeHtmlEntities,
  invalid,
  readMailHtml
} from './template-content'

export const PAPER_WIDTHS = { desktop: 640, tablet: 520, mobile: 380 } as const
export type MailViewport = keyof typeof PAPER_WIDTHS

/** 全部类型共用的模板变量（仅占位名，展示文案由后端 metadata 返回） */
export interface MailTemplateVariableMeta {
  name: string
  label: string
}

// ─── 邮件可视化编辑器：Block 数据模型 ────────────────────────────────────────

export type EmailBlockType =
  | 'heading'
  | 'text'
  | 'button'
  | 'link'
  | 'image'
  | 'markdown'
  | 'container'
  | 'section'
  | 'columns'
  | 'divider'
  | 'spacer'
  | 'code'
  | 'inlineCode'
  | 'preview'
  | 'source' // Source-only layout not representable by a palette component.

export type EmailBlockCategory = 'content' | 'layout' | 'advanced'

export interface EmailBlock {
  id: string
  type: EmailBlockType
  layerName?: string
  props: Record<string, string>
  original?: { html: string; props: string }
}

export interface EmailBlockTypeMeta {
  type: EmailBlockType
  labelKey: string
  icon: string
  category: EmailBlockCategory
  defaultProps: Record<string, string>
}

export const EMAIL_BLOCK_TYPES: EmailBlockTypeMeta[] = [
  {
    type: 'heading',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.heading',
    icon: 'EditPen',
    category: 'content',
    defaultProps: { level: 'h2', content: 'Heading', textAlign: 'left', color: '#111827' }
  },
  {
    type: 'text',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.text',
    icon: 'Document',
    category: 'content',
    defaultProps: {
      content: 'Your text here.',
      textAlign: 'left',
      color: '#374151',
      fontSize: '14px'
    }
  },
  {
    type: 'button',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.button',
    icon: 'Position',
    category: 'content',
    defaultProps: {
      content: 'Button',
      href: 'https://',
      textAlign: 'center',
      backgroundColor: '#1d4ed8',
      color: '#ffffff'
    }
  },
  {
    type: 'link',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.link',
    icon: 'Link',
    category: 'content',
    defaultProps: { content: 'Link text', href: 'https://', textAlign: 'left', color: '#2563eb' }
  },
  {
    type: 'image',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.image',
    icon: 'Picture',
    category: 'content',
    defaultProps: { src: '', alt: '', width: '', height: '', textAlign: 'center' }
  },
  {
    type: 'markdown',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.markdown',
    icon: 'Memo',
    category: 'content',
    defaultProps: { content: '**Bold** and _italic_.\n\n- First item\n- Second item' }
  },
  {
    type: 'inlineCode',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.inlineCode',
    icon: 'Tickets',
    category: 'content',
    defaultProps: { content: 'inlineCode', color: '#111827', backgroundColor: '#f1f5f9' }
  },
  {
    type: 'container',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.container',
    icon: 'Box',
    category: 'layout',
    defaultProps: { content: 'Container content', backgroundColor: '#ffffff', padding: '20px' }
  },
  {
    type: 'section',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.section',
    icon: 'Grid',
    category: 'layout',
    defaultProps: { backgroundColor: '#f9fafb', padding: '16px', content: '' }
  },
  {
    type: 'columns',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.columns',
    icon: 'Operation',
    category: 'layout',
    defaultProps: { col1: 'Column one', col2: 'Column two', textAlign: 'left' }
  },
  {
    type: 'divider',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.divider',
    icon: 'SemiSelect',
    category: 'layout',
    defaultProps: { color: '#e5e7eb' }
  },
  {
    type: 'spacer',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.spacer',
    icon: 'Rank',
    category: 'layout',
    defaultProps: { height: '24px' }
  },
  {
    type: 'code',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.code',
    icon: 'Cpu',
    category: 'advanced',
    defaultProps: {
      content: 'const hello = "world"',
      lang: 'javascript',
      fontSize: '13px',
      backgroundColor: '#0f172a'
    }
  },
  {
    type: 'preview',
    labelKey: 'pages.config.mailTemplate.editor.blockTypes.preview',
    icon: 'View',
    category: 'advanced',
    defaultProps: { content: 'This preheader appears in the inbox preview.' }
  }
]

export const EMAIL_BLOCK_CATEGORIES: EmailBlockCategory[] = ['content', 'layout', 'advanced']

export function getBlockTypesByCategory(category: EmailBlockCategory): EmailBlockTypeMeta[] {
  return EMAIL_BLOCK_TYPES.filter((meta) => meta.category === category)
}

const BLOCK_TYPE_META_BY_TYPE: Record<string, EmailBlockTypeMeta> = EMAIL_BLOCK_TYPES.reduce(
  (acc, meta) => {
    acc[meta.type] = meta
    return acc
  },
  {} as Record<string, EmailBlockTypeMeta>
)

export function getBlockTypeMeta(type: EmailBlockType): EmailBlockTypeMeta | undefined {
  return Object.hasOwn(BLOCK_TYPE_META_BY_TYPE, type) ? BLOCK_TYPE_META_BY_TYPE[type] : undefined
}

export function createBlock(type: EmailBlockType): EmailBlock {
  const meta = getBlockTypeMeta(type)
  const props = meta ? { ...meta.defaultProps } : {}
  return {
    id: `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
    type,
    props
  }
}

export function renderMarkdown(src: string): string {
  if (!src || !src.trim()) return ''
  const lines = src.replace(/\r\n/g, '\n').split('\n')
  const html: string[] = []
  let listType: 'ul' | 'ol' | null = null

  const closeList = () => {
    if (listType) {
      html.push(`</${listType}>`)
      listType = null
    }
  }

  // Format text runs only. Never run emphasis, variable expansion or a second Markdown
  // pass over an emitted URL, code span, HTML attribute, or substituted sample value.
  const inline = (text: string): string => {
    const token = /`([^`]+)`|(!?)\[([^\]]*)\]\(([^)]+)\)|\*\*([^*]+)\*\*|\*([^*]+)\*|_([^_]+)_/g
    const literal = (s: string) => {
      if (/<(?:[a-z][\w:-]*(?=[\s/>])|\/[a-z]|[!?])/i.test(s)) invalid('markup')
      return escapeHtmlEntities(s)
    }
    let result = '',
      end = 0
    for (const m of text.matchAll(token)) {
      result += literal(text.slice(end, m.index))
      end = m.index! + m[0].length
      if (m[1] !== undefined)
        result += `<code style="background:#f1f5f9;padding:1px 5px;border-radius:4px;font-size:13px;">${escapeHtmlEntities(m[1])}</code>`
      else if (m[4] !== undefined)
        result += m[2]
          ? `<img src="${escapeHtmlEntities(m[4])}" alt="${escapeHtmlEntities(m[3])}">`
          : `<a href="${escapeHtmlEntities(m[4])}" style="color:#2563eb;text-decoration:underline;">${literal(m[3])}</a>`
      else if (m[5] !== undefined) result += `<strong>${literal(m[5])}</strong>`
      else result += `<em>${literal(m[6] ?? m[7])}</em>`
    }
    return result + literal(text.slice(end))
  }

  for (const raw of lines) {
    const line = raw.trimEnd()
    const heading = /^(#{1,6})\s+(.*)$/.exec(line)
    const ulItem = /^[-*]\s+(.*)$/.exec(line)
    const olItem = /^(-?\d+)\.\s+(.*)$/.exec(line)

    if (heading) {
      closeList()
      const level = heading[1].length
      html.push(
        `<h${level} style="margin:14px 0 8px;font-weight:600;">${inline(heading[2])}</h${level}>`
      )
    } else if (ulItem) {
      if (listType !== 'ul') {
        closeList()
        html.push('<ul style="margin:8px 0;padding-left:22px;">')
        listType = 'ul'
      }
      html.push(`<li style="margin:4px 0;">${inline(ulItem[1])}</li>`)
    } else if (olItem) {
      if (listType !== 'ol') {
        closeList()
        html.push(`<ol start="${olItem[1]}" style="margin:8px 0;padding-left:22px;">`)
        listType = 'ol'
      }
      html.push(`<li style="margin:4px 0;">${inline(olItem[2])}</li>`)
    } else if (!line.trim()) {
      closeList()
    } else {
      closeList()
      html.push(`<p style="margin:10px 0;font-size:14px;line-height:24px;">${inline(line)}</p>`)
    }
  }
  closeList()
  return html.join('')
}

export interface BlockLayout {
  before: string
  after: string
  locked: boolean
}
export function readBlockLayout(html: string): { blocks: EmailBlock[]; layout: BlockLayout } {
  const doc = readMailHtml(html),
    root = resolveEditableRoot(doc),
    span = originalRange(root)
  // HTML's implicit body parser can omit initial whitespace before its first element.
  const first = root.firstChild
  const omittedPrefix = !span && first?.nodeType === 1 ? originalRange(first as Element)?.start : 0
  const prefix = omittedPrefix && !html.slice(0, omittedPrefix).trim() ? omittedPrefix : 0
  const start = span?.innerStart ?? prefix,
    end = span?.innerEnd ?? html.length
  // Optional/implicit end tags, repaired markup or comments inside the editable range cannot
  // be mapped losslessly to palette blocks. Keep the original source and offer source editing.
  const locked =
    ambiguousLayout(doc) ||
    (!span && /<(!doctype|html|head|body)\b/i.test(html)) ||
    html.slice(start, end).includes('<!--') ||
    Array.from(root.children).some((child) => {
      const r = originalRange(child)
      return !r || r.start < start || r.end > end
    })
  return {
    blocks: nodesToBlocks(Array.from(root.childNodes)),
    layout: { before: html.slice(0, start), after: html.slice(end), locked }
  }
}
export function parseHtmlToBlocks(html: string): EmailBlock[] {
  return readBlockLayout(html).blocks
}

function resolveEditableRoot(doc: Document): HTMLElement {
  let root = doc.body
  while (
    root.children.length === 1 &&
    Array.from(root.childNodes).every((n) => n.nodeType !== 3 || !n.textContent?.trim()) &&
    isWrapperElement(root.children[0])
  ) {
    root = root.children[0] as HTMLElement
  }
  return root
}

function isWrapperElement(element: Element): boolean {
  if (!['div', 'main', 'section'].includes(element.localName)) return false
  // A palette node cannot inherit presentation from an envelope omitted by the canvas.
  // Keep such an envelope as one source block instead of showing a misleading flattened layout.
  const inherited = /^(?:white-space|font(?:-.+)?|line-height|color|text-align|letter-spacing)$/
  if (Object.keys(declarations(attr(element, 'style'))).some((key) => inherited.test(key)))
    return false
  // Preheaders and spacers are palette blocks, not an envelope. All other layout wrappers,
  // including a width-only div containing just text, remain part of the author's source.
  if (
    styleValue(element, 'display') === 'none' ||
    (styleValue(element, 'height') && !(element.textContent || '').trim())
  )
    return false
  return element.children.length > 0 || !!attr(element, 'style') || !!attr(element, 'width')
}

function nodesToBlocks(nodes: Node[]): EmailBlock[] {
  const blocks: EmailBlock[] = []
  let textBuffer = ''
  let prefix = ''
  const inline = (node: Node) =>
    node.nodeType === 1 &&
    /^(?:span|a|img|b|strong|i|em|u|s|del|ins|small|big|sub|sup|mark|code|kbd|samp|br|wbr)$/.test(
      (node as Element).localName
    )
  const retainWhitespace = (block: EmailBlock, value: string, before: boolean) => {
    if (block.type === 'source')
      block.props.content = before ? value + block.props.content : block.props.content + value
    else if (block.original)
      block.original.html = before ? value + block.original.html : block.original.html + value
  }

  const flushText = () => {
    const text = normalizeText(textBuffer)
    if (text) {
      const block = hasSignificantWhitespace(textBuffer)
        ? { ...createBlock('source'), props: { content: escapeHtmlEntities(textBuffer) } }
        : createTextBlock(text)
      block.original = {
        html: escapeHtmlEntities(textBuffer),
        props: JSON.stringify(block.props)
      }
      blocks.push(block)
    } else if (textBuffer) {
      const value = escapeHtmlEntities(textBuffer)
      const previous = blocks.at(-1)
      if (previous) retainWhitespace(previous, value, false)
      else prefix += value
    }
    textBuffer = ''
  }

  for (let index = 0; index < nodes.length; index++) {
    const node = nodes[index]
    if (inline(node)) {
      let end = index + 1
      while (end < nodes.length && (nodes[end].nodeType === 3 || inline(nodes[end]))) end++
      if (end > index + 1 || textBuffer) {
        const content =
          prefix +
          escapeHtmlEntities(textBuffer) +
          nodes.slice(index, end).map(definitionHtml).join('')
        prefix = ''
        textBuffer = ''
        blocks.push({ ...createBlock('source'), props: { content } })
        index = end - 1
        continue
      }
    }
    if (node.nodeType === 3) {
      textBuffer += node.textContent || ''
      continue
    }

    if (node.nodeType !== 1) {
      continue
    }

    flushText()
    const next = elementToBlocks(node as HTMLElement)
    if (prefix && next.length) {
      retainWhitespace(next[0], prefix, true)
      prefix = ''
    }
    blocks.push(...next)
  }

  flushText()
  return blocks
}

function elementToBlocks(element: HTMLElement): EmailBlock[] {
  // Recover the editor's own image/button alignment wrappers as editable components.
  const child = element.firstElementChild
  const single =
    element.localName === 'div' &&
    element.children.length === 1 &&
    child &&
    ['img', 'a'].includes(child.localName) &&
    !child.children.length &&
    Array.from(element.childNodes).every(
      (n) => n === child || (n.nodeType === 3 && !n.textContent?.trim())
    )
  const leaf = single ? (child as HTMLElement) : element
  const block = elementToBlock(leaf)
  const significantWhitespace = (node: Node): boolean =>
    node.nodeType === 3
      ? !!node.textContent && hasSignificantWhitespace(node.textContent)
      : Array.from(node.childNodes).some(significantWhitespace)
  const complex =
    (leaf.localName === 'table' && leaf.querySelectorAll('td').length > 2) ||
    leaf.querySelector('a,img,table') !== null ||
    (leaf.localName !== 'pre' && leaf.querySelector('b,strong,i,em,code') !== null) ||
    (!['pre', 'code'].includes(leaf.localName) && significantWhitespace(leaf))
  if (complex || !block) {
    // Do not flatten nested links/images/tables into text (or silently drop their addresses).
    return [{ ...createBlock('source'), props: { content: definitionHtml(element) } }]
  }
  block.original = { html: definitionHtml(element), props: JSON.stringify(block.props) }
  return [block]
}

function elementToBlock(element: HTMLElement): EmailBlock | null {
  const id = `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`
  const tag = element.tagName.toLowerCase()

  if (tag === 'div' && styleValue(element, 'display') === 'none')
    return { id, type: 'preview', props: { content: element.textContent || '' } }
  if (tag === 'div' && styleValue(element, 'height') && !(element.textContent || '').trim())
    return { id, type: 'spacer', props: { height: styleValue(element, 'height') } }
  if (tag === 'pre') {
    const code = element.querySelector('code')
    const className = attr(code, 'class') || attr(element, 'class')
    return {
      id,
      type: 'code',
      props: {
        content: code?.textContent || element.textContent || '',
        lang: extractCodeLanguage(className),
        fontSize: styleValue(element, 'font-size') || '13px',
        backgroundColor: styleValue(element, 'background-color') || '#0f172a'
      }
    }
  }

  if (tag === 'code') {
    return {
      id,
      type: 'inlineCode',
      props: {
        content: element.textContent || '',
        color: styleValue(element, 'color') || '#111827',
        backgroundColor: styleValue(element, 'background-color') || '#f1f5f9'
      }
    }
  }

  if (/^h[1-6]$/.test(tag)) {
    return {
      id,
      type: 'heading',
      props: {
        level: tag,
        content: normalizeText(textWithLineBreaks(element)),
        textAlign: styleValue(element, 'text-align') || 'left',
        color: styleValue(element, 'color') || '#111827'
      }
    }
  }

  if (tag === 'hr') {
    return {
      id,
      type: 'divider',
      props: { color: styleValue(element, 'border-top-color') || '#e5e7eb' }
    }
  }

  if (tag === 'img') {
    return {
      id,
      type: 'image',
      props: {
        src: attr(element, 'src'),
        alt: attr(element, 'alt'),
        width: styleValue(element, 'width') || attr(element, 'width'),
        height: styleValue(element, 'height') || attr(element, 'height'),
        textAlign: styleValue(element.parentElement, 'text-align') || 'center'
      }
    }
  }

  if (tag === 'a') {
    const text = normalizeText(textWithLineBreaks(element))
    const href = attr(element, 'href')
    const backgroundColor = styleValue(element, 'background-color')
    if (backgroundColor) {
      return {
        id,
        type: 'button',
        props: {
          content: text,
          href,
          textAlign: styleValue(element.parentElement, 'text-align') || 'center',
          backgroundColor,
          color: styleValue(element, 'color') || '#ffffff'
        }
      }
    }
    return {
      id,
      type: 'link',
      props: {
        content: text || href,
        href,
        textAlign:
          styleValue(element, 'text-align') ||
          styleValue(element.parentElement, 'text-align') ||
          'left',
        color: styleValue(element, 'color') || '#2563eb'
      }
    }
  }

  if (tag === 'ul' || tag === 'ol') {
    const content = listToMarkdown(element, tag === 'ol')
    if (content === undefined) return null
    return {
      id,
      type: 'markdown',
      props: { content }
    }
  }

  if (tag === 'p' || tag === 'span' || (tag === 'div' && !hasBlockElementChildren(element))) {
    if (hasRichInlineMarkup(element)) {
      return {
        id,
        type: 'markdown',
        props: { content: normalizeText(textWithLineBreaks(element)) }
      }
    }
    return {
      id,
      type: 'text',
      props: {
        content: normalizeText(textWithLineBreaks(element)),
        textAlign: styleValue(element, 'text-align') || 'left',
        color: styleValue(element, 'color') || '#374151',
        fontSize: styleValue(element, 'font-size') || '14px'
      }
    }
  }

  if (tag === 'table') {
    const cells = Array.from(element.querySelectorAll('td'))
    if (cells.length === 2) {
      const first = cells[0] as HTMLElement
      const second = cells[1] as HTMLElement
      return {
        id,
        type: 'columns',
        props: {
          col1: normalizeText(textWithLineBreaks(first)),
          col2: normalizeText(textWithLineBreaks(second)),
          textAlign: styleValue(first, 'text-align') || 'left'
        }
      }
    }
    const cell = cells[0] as HTMLElement | undefined
    return {
      id,
      type: 'section',
      props: {
        backgroundColor:
          styleValue(cell, 'background-color') ||
          styleValue(element, 'background-color') ||
          '#f9fafb',
        padding: styleValue(cell, 'padding') || '16px',
        content: normalizeText(textWithLineBreaks(cell || element))
      }
    }
  }

  return null
}

function createTextBlock(content: string, element?: HTMLElement): EmailBlock {
  return {
    id: `block_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
    type: 'text',
    props: {
      content,
      textAlign: styleValue(element, 'text-align') || 'left',
      color: styleValue(element, 'color') || '#374151',
      fontSize: styleValue(element, 'font-size') || '14px'
    }
  }
}

function hasBlockElementChildren(element: HTMLElement): boolean {
  return Array.from(element.children).some((child) =>
    /^(div|p|h[1-6]|table|section|main|article|header|footer|ul|ol|li|pre|script|style|hr|img)$/i.test(
      child.tagName
    )
  )
}

function hasRichInlineMarkup(element: HTMLElement): boolean {
  return Array.from(element.children).some((child) =>
    /^(strong|b|em|i|u|s|del|ul|ol|li|code|a)$/i.test(child.tagName)
  )
}

function styleValue(element: Element | null | undefined, name: string): string {
  return declarations(attr(element, 'style'))[name] || ''
}

function textWithLineBreaks(node: Node): string {
  if (node.nodeType === 3) return node.textContent || ''
  if (node.nodeType !== 1) return ''

  const element = node as HTMLElement
  const tag = element.tagName.toLowerCase()
  if (tag === 'br') return '\n'

  let value = ''
  element.childNodes.forEach((child) => {
    value += textWithLineBreaks(child)
  })
  if (/^(p|div|section|li|tr)$/i.test(tag)) value += '\n'
  return value
}

function normalizeText(value: string): string {
  return value
    .replace(/\r\n/g, '\n')
    .replace(/\u00a0/g, ' ')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim()
}

function hasSignificantWhitespace(content: string): boolean {
  return /^\s|\s$|[^\S ]| {2}/.test(content)
}

function listToMarkdown(element: HTMLElement, ordered: boolean): string | undefined {
  const items = Array.from(element.children)
  // Nested/inline markup and Markdown-looking literal text cannot be flattened losslessly.
  // Keep those lists in the existing source editor instead of changing their semantics.
  if (
    !items.length ||
    Array.from(element.childNodes).some(
      (node) => node.nodeType === 3 && node.textContent?.trim()
    ) ||
    items.some(
      (item) =>
        item.localName !== 'li' ||
        item.children.length ||
        !item.textContent?.trim() ||
        hasSignificantWhitespace(item.textContent) ||
        /[\r\n`*_[\]<>]/.test(item.textContent)
    )
  )
    return
  const reversed = Object.hasOwn(originalAttributes(element), 'reversed')
  const authoredStart = attr(element, 'start')
  if (authoredStart && !/^[+-]?\d+$/.test(authoredStart.trim())) return
  const start = authoredStart ? Number(authoredStart) : reversed ? items.length : 1
  if (!Number.isSafeInteger(start) || start < -2147483648 || start > 2147483647) return
  return items
    .map(
      (item, index) =>
        `${ordered ? `${start + index * (reversed ? -1 : 1)}.` : '-'} ${item.textContent}`
    )
    .join('\n')
}

function editOriginalList(block: EmailBlock, element: Element, before: unknown): string {
  if (!block.original || typeof before !== 'string') return invalid('draft')
  const previous = before.split('\n')
  const next = block.props.content.replace(/\r\n/g, '\n').split('\n')
  const items = Array.from(element.children)
  if (next.length !== items.length || previous.length !== items.length) return invalid('layout')
  let html = block.original.html
  for (let index = items.length - 1; index >= 0; index--) {
    const oldLine = /^(-|\d+\.|-\d+\.) (.*)$/.exec(previous[index])
    const line = /^(-|\d+\.|-\d+\.) (.*)$/.exec(next[index])
    const range = originalRange(items[index])
    // Adding/removing items or changing list kinds/numbers needs explicit source editing:
    // there is no unambiguous mapping of those changes to the original per-item styles.
    if (
      !oldLine ||
      !line ||
      oldLine[1] !== line[1] ||
      items[index].localName !== 'li' ||
      !range ||
      hasSignificantWhitespace(line[2])
    )
      return invalid('layout')
    if (next[index] === previous[index]) continue
    const rendered = renderMarkdown(next[index])
    const child = readMailHtml(rendered).body.querySelector('li')
    const inner = child && originalRange(child)
    if (!inner) return invalid('layout')
    html =
      html.slice(0, range.innerStart) +
      rendered.slice(inner.innerStart, inner.innerEnd) +
      html.slice(range.innerEnd)
  }
  return html
}

function extractCodeLanguage(className: string): string {
  const match = /(?:language|lang)-([a-z0-9_+-]+)/i.exec(className)
  return match?.[1] || ''
}

function editOriginalBlock(block: EmailBlock): string | undefined {
  if (!block.original || block.type === 'source') return
  const original: unknown = JSON.parse(block.original.props)
  if (!original || typeof original !== 'object' || Array.isArray(original)) return
  const fields = original as Record<string, unknown>
  const changed = Object.keys(block.props).filter((key) => block.props[key] !== fields[key])
  const doc = readMailHtml(block.original.html)
  const root = doc.body.firstElementChild
  if (block.type === 'markdown')
    return root && ['ol', 'ul'].includes(root.localName)
      ? editOriginalList(block, root, fields.content)
      : undefined
  if (!root)
    return changed.every((key) => key === 'content')
      ? escapeHtmlEntities(block.props.content)
      : undefined
  const tag = block.type === 'image' ? 'img' : ['button', 'link'].includes(block.type) ? 'a' : ''
  const element = tag && root.localName !== tag ? root.querySelector(tag) : root
  if (!element) return
  const cells = Array.from(element.querySelectorAll('td'))
  const contentElement =
    block.type === 'code'
      ? (element.querySelector('code') ?? element)
      : block.type === 'section' || block.type === 'container'
        ? (cells[0] ?? element)
        : element
  const edits: { start: number; end: number; text: string }[] = []
  const attributes = new Map<Element, Record<string, string>>()
  const attrs = (node: Element) => {
    if (!attributes.has(node)) attributes.set(node, originalAttributes(node))
    return attributes.get(node)!
  }
  const style = (node: Element, key: string, value: string) => {
    const target = attrs(node)
    const css = declarations(target.style || '')
    delete css[key]
    if (value) css[key] = value
    target.style = Object.entries(css)
      .map(([name, value]) => `${name}:${value}`)
      .join(';')
  }
  const styles: Record<string, string> = {
    color: 'color',
    backgroundColor: 'background-color',
    fontSize: 'font-size',
    padding: 'padding',
    textAlign: 'text-align'
  }
  for (const key of changed) {
    const value = block.props[key]
    if (key === 'content' || key === 'col1' || key === 'col2') {
      const target = key === 'col1' ? cells[0] : key === 'col2' ? cells[1] : contentElement
      const range = target && originalRange(target)
      if (!range) return
      edits.push({
        start: range.innerStart,
        end: range.innerEnd,
        text: ['text', 'section', 'container', 'columns'].includes(block.type)
          ? renderTextContent(value)
          : escapeHtmlEntities(value)
      })
    } else if (key === 'src' || key === 'alt' || key === 'href') {
      attrs(element)[key] = value
    } else if (key === 'width' || key === 'height') {
      if (block.type === 'spacer') {
        style(element, 'height', value)
        style(element, 'line-height', value)
        continue
      }
      const target = attrs(element)
      if (value) target[key] = value
      else delete target[key]
      if (Object.hasOwn(declarations(target.style || ''), key))
        style(element, key, /^\d+(?:\.\d+)?$/.test(value) ? `${value}px` : value)
    } else if (styles[key]) {
      if (block.type === 'divider') {
        // Keep an authored border shorthand; the longhand changes only its color.
        style(element, 'border-color', value)
      } else if (block.type === 'columns') {
        cells.forEach((cell) => style(cell, styles[key], value))
      } else {
        style(
          block.type === 'section' || (block.type === 'container' && key === 'padding')
            ? contentElement
            : key === 'textAlign'
              ? root
              : element,
          styles[key],
          value
        )
      }
    } else if (key === 'level') {
      const range = originalRange(element)
      if (!range) return
      attrs(element)
      edits.push({ start: range.innerEnd, end: range.end, text: `</${value}>` })
    } else if (key === 'lang') {
      const target = attrs(contentElement)
      const classes = (target.class || '').split(/\s+/).filter((s) => !/^(language|lang)-/.test(s))
      target.class = [...classes, `language-${value}`].filter(Boolean).join(' ')
    } else return
  }
  for (const [node, values] of attributes) {
    const range = originalRange(node)
    if (!range) return
    edits.push({
      start: range.start,
      end: range.innerStart,
      text: `<${node === element && changed.includes('level') ? block.props.level : node.localName}${Object.entries(
        values
      )
        .map(([key, value]) => ` ${key}="${escapeHtmlEntities(value)}"`)
        .join('')}>`
    })
  }
  return edits
    .sort((a, b) => b.start - a.start)
    .reduce(
      (html, edit) => html.slice(0, edit.start) + edit.text + html.slice(edit.end),
      block.original.html
    )
}

export function serializeBlock(block: EmailBlock): string {
  if (block.original && JSON.stringify(block.props) === block.original.props)
    return block.original.html
  // Dynamic attributes cannot introduce markup. Reject invalid property syntax rather than
  // quietly changing it or interpreting a CSS property as multiple new declarations.
  for (const key of [
    'color',
    'backgroundColor',
    'fontSize',
    'padding',
    'height',
    'width',
    'textAlign'
  ]) {
    const value = block.props[key]
    if (value && /[;<>"'{}]/.test(value)) invalid('style')
  }
  if (block.type === 'heading' && !/^h[1-6]$/.test(block.props.level || 'h2')) invalid('markup')
  // Edit the author's element in place instead of replacing its presentation with palette defaults.
  const edited = editOriginalBlock(block)
  if (edited !== undefined) return edited
  const prop = (key: string, fallback = '') => escapeHtmlEntities(block.props[key] ?? fallback)
  switch (block.type) {
    case 'source':
      return block.props.content
    case 'heading':
      return `<${block.props.level || 'h2'} style="margin:16px 0 8px;font-weight:600;text-align:${block.props.textAlign || 'left'};color:${block.props.color || '#111827'};">${escapeHtmlEntities(block.props.content || '')}</${block.props.level || 'h2'}>`
    case 'text':
      return `<p style="margin:16px 0;text-align:${block.props.textAlign || 'left'};color:${block.props.color || '#374151'};font-size:${block.props.fontSize || '14px'};line-height:24px;">${renderTextContent(block.props.content || '')}</p>`
    case 'button':
      return `<div style="text-align:${block.props.textAlign || 'center'};margin:16px 0;"><a href="${prop('href')}" style="display:inline-block;padding:12px 24px;background-color:${block.props.backgroundColor || '#1d4ed8'};color:${block.props.color || '#ffffff'};border-radius:6px;text-decoration:none;font-weight:500;font-size:14px;">${escapeHtmlEntities(block.props.content || '')}</a></div>`
    case 'link':
      return `<a href="${prop('href')}" style="display:inline-block;color:${block.props.color || '#2563eb'};text-decoration:underline;text-align:${block.props.textAlign || 'left'};margin:12px 0;font-size:14px;">${escapeHtmlEntities(block.props.content || block.props.href || '')}</a>`
    case 'image':
      return `<div style="text-align:${block.props.textAlign || 'center'};margin:16px 0;"><img src="${prop('src')}" alt="${escapeHtmlEntities(block.props.alt || '')}"${block.props.width ? ` width="${prop('width')}"` : ''}${block.props.height ? ` height="${prop('height')}"` : ''} style="display:inline-block;max-width:100%;" /></div>`
    case 'markdown':
      return renderMarkdown(block.props.content || '')
    case 'container':
      return `<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0" style="width:100%;margin:16px auto;background-color:${block.props.backgroundColor || '#ffffff'};"><tr><td style="padding:${block.props.padding || '20px'};font-size:14px;line-height:24px;color:#374151;">${renderTextContent(block.props.content || '')}</td></tr></table>`
    case 'section':
      return `<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0"><tr><td style="background-color:${block.props.backgroundColor || '#f9fafb'};padding:${block.props.padding || '16px'};border-radius:8px;font-size:14px;line-height:24px;color:#374151;">${renderTextContent(block.props.content || '')}</td></tr></table>`
    case 'columns':
      return `<table role="presentation" width="100%" cellspacing="0" cellpadding="0" border="0"><tr><td style="padding:0 8px;text-align:${block.props.textAlign || 'left'};font-size:14px;line-height:24px;color:#374151;">${renderTextContent(block.props.col1 || '')}</td><td style="padding:0 8px;text-align:${block.props.textAlign || 'left'};font-size:14px;line-height:24px;color:#374151;">${renderTextContent(block.props.col2 || '')}</td></tr></table>`
    case 'divider':
      return `<hr style="border:0;border-top:1px solid ${block.props.color || '#e5e7eb'};margin:20px 0;" />`
    case 'spacer':
      return `<div style="height:${block.props.height || '24px'};line-height:${block.props.height || '24px'};font-size:1px;">&nbsp;</div>`
    case 'code':
      return `<pre style="margin:16px 0;padding:16px;background-color:${block.props.backgroundColor || '#0f172a'};color:#e2e8f0;border-radius:8px;overflow-x:auto;font-family:SFMono-Regular,Menlo,Consolas,monospace;font-size:${block.props.fontSize || '13px'};line-height:1.6;"><code>${escapeHtmlEntities(block.props.content || '')}</code></pre>`
    case 'inlineCode':
      return `<code style="display:inline-block;margin:10px 0;padding:2px 7px;color:${block.props.color || '#111827'};background-color:${block.props.backgroundColor || '#f1f5f9'};border-radius:5px;font-family:SFMono-Regular,Menlo,Consolas,monospace;font-size:13px;line-height:20px;">${escapeHtmlEntities(block.props.content || '')}</code>`
    case 'preview':
      return `<div style="display:none;max-height:0;overflow:hidden;">${escapeHtmlEntities(block.props.content || '')}</div>`
    default:
      return invalid('draft')
  }
}
export function serializeBlocksToHtml(
  blocks: EmailBlock[],
  language = 'en',
  source?: BlockLayout | string
): string {
  if (language !== 'zh' && language !== 'en') invalid('category')
  const layout = typeof source === 'string' ? readBlockLayout(source).layout : source
  if (layout?.locked) invalid('layout')
  const body = blocks.map(serializeBlock).join('')
  if (layout) return layout.before + body + layout.after
  return blocks.length
    ? `<!DOCTYPE html><html lang="${language}"><head><meta charset="utf-8" /><meta name="viewport" content="width=device-width, initial-scale=1" /></head><body><div style="max-width:600px;margin:0 auto;padding:20px;">${body}</div></body></html>`
    : ''
}

function renderTextContent(value: string): string {
  return escapeHtmlEntities(value).replace(/\r\n|\r|\n/g, '<br />')
}
