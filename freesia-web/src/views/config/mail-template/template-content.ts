/** Only the neutral tree goes into the HTML parser: no original attributes, CSS or loadable
 * elements. Keep the author's attributes out-of-band for editing/serialization. All display sinks
 * use a separate, passive projection, including for server-rendered samples and restored drafts. */
const words = (value: string) => new Set(value.split(/\s+/))
const tags = words(
  'html head meta title body main section article header footer div span p h1 h2 h3 h4 h5 h6 br hr a img b strong i em u s del ins small big sub sup mark font center blockquote q pre code kbd samp ul ol li dl dt dd table caption colgroup col thead tbody tfoot tr th td figure figcaption address abbr bdi bdo wbr'
)
const emptyTags = words('meta br hr img col wbr')
const attributes = words(
  'id class lang dir style title role align valign hidden width height bgcolor border cellspacing cellpadding colspan rowspan scope abbr nowrap start reversed'
)
const cssProperties = words(
  'font font-family font-weight font-style font-size line-height color background background-color text-align text-decoration letter-spacing vertical-align white-space border border-top border-right border-bottom border-left border-style border-color border-width border-radius border-collapse border-spacing padding padding-top padding-bottom padding-left padding-right margin margin-top margin-bottom margin-left margin-right display width max-width min-width height min-height max-height overflow overflow-x overflow-y visibility opacity word-break word-wrap overflow-wrap table-layout'
)
// Do not let a projected font name select an application @font-face and trigger its loader.
const passiveAttrs = words(
  'dir lang hidden align valign width height bgcolor border cellspacing cellpadding colspan rowspan scope nowrap start reversed'
)
const control = /\p{Cc}|\u2028|\u2029/u
const hasToken = (s: string) => s.includes('{{') || s.includes('}}')
const sources = new WeakMap<Element, Record<string, string>>()
interface SourceRange {
  tag: string
  start: number
  innerStart: number
  innerEnd: number
  end: number
}
const ranges = new WeakMap<Element, SourceRange>()
const ambiguous = new WeakSet<Document>()
export const originalRange = (el: Element) => ranges.get(el)
export const ambiguousLayout = (doc: Document) => ambiguous.has(doc)
export type TemplateProblem =
  | 'markup'
  | 'attribute'
  | 'url'
  | 'style'
  | 'variables'
  | 'subject'
  | 'body'
  | 'codeBody'
  | 'category'
  | 'draft'
  | 'layout'
  | 'unknown'
  | 'depth'
  | 'duplicateStyle'
  | 'subjectControl'
  | 'subjectSize'
  | 'bodySize'
export class TemplateInputError extends Error {
  readonly category: TemplateProblem
  constructor(category: TemplateProblem) {
    super(category)
    this.category = category
  }
}
export function invalid(category: TemplateProblem): never {
  throw new TemplateInputError(category)
}
export const problemKey = (error: unknown) =>
  `pages.config.mailTemplate.validation.${error instanceof TemplateInputError ? error.category : 'unknown'}`
export function escapeHtml(s: string) {
  return s
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;')
}
function decodeAttribute(s: string): string {
  if (!s.includes('&')) return s
  // Only the HTML character-reference decoder is needed. Quotes and '<' cannot create markup.
  const t = document.createElement('template')
  t.innerHTML = `<span title="${s.replaceAll('"', '&quot;').replaceAll('<', '&lt;')}"></span>`
  return t.content.firstElementChild!.getAttribute('title')!
}
export function declarations(input: string) {
  const result: Record<string, string> = Object.create(null)
  for (const decl of input.split(';')) {
    if (!decl.trim()) continue
    const split = decl.indexOf(':')
    const key = decl.slice(0, split).trim().toLowerCase()
    const value = decl
      .slice(split + 1)
      .trim()
      .replace(/[\t\r\n\f ]+/g, ' ')
    const plain = value.replace(/ *!important$/i, '')
    if (Object.hasOwn(result, key)) invalid('duplicateStyle')
    if (
      split < 1 ||
      !cssProperties.has(key) ||
      !(
        /^[a-z\d #%,.'"-]+$/i.test(plain) ||
        /^rgba?\( *[\d.%]+ *(?:, *[\d.%]+ *){2,3}\)$/i.test(plain)
      ) ||
      (/["']/.test(plain) && key !== 'font-family')
    )
      invalid('style')
    result[key] = value
  }
  return result
}
function checkAttribute(tag: string, key: string, value: string) {
  if (hasToken(key) || hasToken(value)) invalid('variables')
  if ((tag === 'img' && key === 'src') || (tag === 'a' && key === 'href')) {
    if (
      control.test(value) ||
      /^(?:javascript|vbscript|livescript|mocha|blob|filesystem|view-source|jar):/i.test(
        value.trim()
      ) ||
      (/^data:/i.test(value.trim()) &&
        !(
          tag === 'img' &&
          /^data:image\/(?:png|gif|jpeg|webp);base64,[a-z\d+/=]*$/i.test(value.trim())
        ))
    )
      invalid('url')
    return
  }
  if (
    !(
      attributes.has(key) ||
      /^aria-[a-z-]+$/.test(key) ||
      (tag === 'meta' && ['charset', 'name', 'content'].includes(key)) ||
      (tag === 'a' && ['target', 'rel', 'download', 'name'].includes(key)) ||
      (tag === 'img' && key === 'alt') ||
      (tag === 'font' && ['face', 'size', 'color'].includes(key))
    )
  )
    invalid('attribute')
  if (key === 'style') declarations(value)
}
export function attr(el: Element | null | undefined, key: string) {
  return (el && sources.get(el)?.[key]) || ''
}
export function originalAttributes(el: Element) {
  return { ...sources.get(el) }
}
export function readMailHtml(html: string): Document {
  if (typeof html !== 'string' || !html.trim()) invalid('body')
  if (html.length > 512 * 1024) invalid('bodySize')
  if (html.includes('\0')) invalid('markup')
  // Tokenize only mail's static HTML sublanguage. No regex replacement on live HTML: unknown or
  // ambiguous syntax fails closed; even accepted href/src/style never reach the native parser.
  const token =
    /<!--([\s\S]*?)-->|<!doctype\s+html\s*>|<\/(\w+)\s*>|<([a-z][\w-]*)|([^<]+)|<(?![a-z!/{}?])/iy
  const attribute = /\s*([^\s<>"'=/`]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'`=<>]+)))?/y
  const endTag = /\s*(\/?)>/y
  const neutral: string[] = []
  const args: Record<string, string>[] = []
  const spans: SourceRange[] = []
  const stack: SourceRange[] = []
  let balanced = true
  let i = 0
  while (i < html.length) {
    token.lastIndex = i
    const m = token.exec(html)
    if (!m) invalid('markup')
    i = token.lastIndex
    if (m[1] !== undefined) {
      if (hasToken(m[1])) invalid('variables')
      if (/^\s*(?:\[if|<!\[endif|[?!])/i.test(m[1])) invalid('markup')
      continue
    }
    if (m[4] || m[0] === '<') {
      neutral.push(m[4] || '&lt;')
      continue
    }
    if (!m[2] && !m[3]) {
      neutral.push('<!doctype html>')
      continue
    }
    const tag = (m[2] || m[3]).toLowerCase()
    if (!tags.has(tag)) invalid('markup')
    if (m[2]) {
      const span = stack.pop()
      if (span?.tag !== tag) balanced = false
      else {
        span.innerEnd = m.index
        span.end = i
      }
      neutral.push(`</${tag}>`)
      continue
    }
    const attrs: Record<string, string> = Object.create(null)
    while (true) {
      endTag.lastIndex = i
      const end = endTag.exec(html)
      if (end) {
        if (end[1] && !emptyTags.has(tag)) invalid('markup')
        i = endTag.lastIndex
        break
      }
      attribute.lastIndex = i
      const a = attribute.exec(html)
      if (!a || !/^\s/.test(a[0])) invalid('attribute')
      const key = a[1].toLowerCase()
      if (Object.hasOwn(attrs, key)) invalid('attribute')
      const value = decodeAttribute(a[2] ?? a[3] ?? a[4] ?? '')
      checkAttribute(tag, key, value)
      attrs[key] = value
      i = attribute.lastIndex
    }
    if (
      tag === 'meta' &&
      attrs.charset?.toLowerCase() !== 'utf-8' &&
      attrs.name?.toLowerCase() !== 'viewport'
    )
      invalid('attribute')
    // img without a src/srcset, meta without http-equiv, a without href: no fetch or navigation.
    neutral.push(`<${tag} data-mail-node="${args.length}">`)
    args.push(attrs)
    const span = { tag, start: m.index, innerStart: i, innerEnd: i, end: i }
    spans.push(span)
    if (!emptyTags.has(tag)) stack.push(span)
  }
  const doc = new DOMParser().parseFromString(neutral.join(''), 'text/html')
  const nodes = doc.querySelectorAll('[data-mail-node]')
  if (nodes.length !== args.length) invalid('markup') // parser dropped or duplicated author markup
  for (const el of Array.from(nodes)) {
    const index = Number(el.getAttribute('data-mail-node'))
    sources.set(el, args[index])
    ranges.set(el, spans[index])
  }
  if (!balanced || stack.length) ambiguous.add(doc)
  return doc
}
export function imageDimension(value: string, fallback: string) {
  if (/^\d+(?:\.\d+)?$/.test(value)) return `${value}px`
  return /^(?:\d+(?:\.\d+)?(?:px|pt|em|rem|%)|auto)$/i.test(value) ? value : fallback
}
const localFonts = new Set([
  'serif',
  'sans-serif',
  'monospace',
  'system-ui',
  'ui-sans-serif',
  'ui-serif',
  'ui-monospace',
  'arial',
  'helvetica',
  'times new roman',
  'georgia',
  'verdana',
  'tahoma',
  'courier new',
  'menlo',
  'consolas',
  'sfmono-regular'
])
function localFamily(value: string) {
  const families = value.split(',').map((s) => s.trim().replace(/^['"]|['"]$/g, ''))
  return families.filter((f) => localFonts.has(f.toLowerCase())).join(',') || 'sans-serif'
}
function displayStyle(input: string) {
  const css = declarations(input)
  if (css['font-family']) css['font-family'] = localFamily(css['font-family'])
  if (css.font) {
    // CSSOM is used only on a value already limited to non-resource tokens. Keep safe font
    // metrics while ensuring custom names cannot select an application's downloadable font.
    const probe = document.createElement('span').style
    probe.font = css.font
    delete css.font
    for (const key of ['font-style', 'font-weight', 'font-size', 'line-height']) {
      const value = probe.getPropertyValue(key)
      if (value) css[key] = value
    }
    css['font-family'] = localFamily(probe.fontFamily)
  }
  return Object.entries(css)
    .map(([k, v]) => `${k}:${v}`)
    .join(';')
}
function serialize(el: Node, display: boolean, text: (s: string) => string, depth = 0): string {
  if (depth > 128) invalid('depth')
  if (el.nodeType === 3) return escapeHtml(text(el.textContent || ''))
  if (el.nodeType !== 1) return ''
  const element = el as Element
  const tag = element.localName
  const attrs = sources.get(element) || {}
  const children = () =>
    Array.from(el.childNodes, (child) => serialize(child, display, text, depth + 1)).join('')
  if (display && ['head', 'meta', 'title'].includes(tag)) return ''
  if (display && tag === 'img') {
    const css = declarations(attrs.style || '')
    const width = imageDimension(css.width || attrs.width || '', '120px')
    const height = imageDimension(css.height || attrs.height || '', '64px')
    return `<span role="img" aria-label="${escapeHtml(attrs.alt || '')}" style="display:inline-block;vertical-align:middle;background:#eef2ff;max-width:100%;width:${width};height:${height};${escapeHtml(displayStyle(attrs.style || ''))}"></span>`
  }
  const outTag = display && tag === 'a' ? 'span' : tag
  const outAttrs = Object.entries(attrs)
    .filter(
      ([key]) =>
        !display ||
        passiveAttrs.has(key) ||
        key === 'style' ||
        (tag === 'font' && ['color', 'face', 'size'].includes(key))
    )
    .map(
      ([k, v]) =>
        ` ${k}="${escapeHtml(display && k === 'style' ? displayStyle(v) : display && k === 'face' ? localFamily(v) : v)}"`
    )
    .join('')
  return `<${outTag}${outAttrs}>${emptyTags.has(outTag) ? '' : children() + `</${outTag}>`}`
}
export const definitionHtml = (el: Node) => serialize(el, false, (s) => s)
export function passiveFragment(html: string, text: (s: string) => string = (s) => s) {
  const doc = readMailHtml(html)
  // Keep safe body presentation, never copy an identifier or a destination to a live document.
  return `<div style="${escapeHtml(displayStyle(attr(doc.body, 'style')))}">${Array.from(doc.body.childNodes, (n) => serialize(n, true, text)).join('')}</div>`
}
export function previewDocument(html: string) {
  const body = passiveFragment(html)
  return `<!doctype html><html><head><meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'"><meta charset="utf-8"><style>html,body{margin:0;padding:0}body{padding:20px;background:#f3f4f6;font-family:Arial,Helvetica,sans-serif;color:#333}.mail-preview-card{max-width:600px;margin:0 auto;background:#fff;border-radius:8px;padding:24px;box-shadow:0 1px 4px rgba(0,0,0,.08)}</style></head><body><div class="mail-preview-card">${body}</div></body></html>`
}

const codePurposes = words(
  'LOGIN_CODE LOGIN_MFA_CODE REGISTER_CODE PASSWORD_RESET_CODE BIND_EMAIL_CODE REBIND_EMAIL_CODE EMAIL_LOGIN_ENABLE_CODE SENSITIVE_OPERATION_CODE'
)
const notices = words('EMAIL_CHANGED_NOTICE PASSWORD_CHANGED_NOTICE')
export function allowedVariables(purpose: string) {
  if (codePurposes.has(purpose)) return ['username', 'appName', 'code', 'validityMinutes']
  if (notices.has(purpose)) return ['username', 'appName']
  return invalid('category')
}
export function textVariables(input: string, allowed: string[], visit: (key: string) => string) {
  let end = 0
  let result = ''
  for (const match of input.matchAll(/\{\{ *([a-zA-Z0-9_]+) *\}\}/g)) {
    const literal = input.slice(end, match.index)
    end = match.index! + match[0].length
    if (
      hasToken(literal) ||
      literal.endsWith('{') ||
      input[end] === '}' ||
      !allowed.includes(match[1])
    )
      invalid('variables')
    result += literal + visit(match[1])
  }
  const tail = input.slice(end)
  if (hasToken(tail)) invalid('variables')
  return result + tail
}
export function sampleText(value: string, purpose: string, sample: Record<string, unknown>) {
  return textVariables(value, allowedVariables(purpose), (key) => {
    const v = sample[key]
    if (key === 'validityMinutes') {
      if (typeof v !== 'number' || !Number.isSafeInteger(v) || v < 1) invalid('variables')
      return String(v)
    }
    if (typeof v !== 'string' || !v.trim()) invalid('variables')
    return v
  })
}
export function validateTemplate(input: {
  sendType: string
  language: string
  subject: string
  content: string
}) {
  if (!['zh', 'en'].includes(input.language)) invalid('category')
  const permitted = allowedVariables(input.sendType)
  if (typeof input.subject !== 'string' || !input.subject.trim()) invalid('subject')
  if (control.test(input.subject)) invalid('subjectControl')
  if ([...input.subject].length > 500) invalid('subjectSize')
  textVariables(input.subject, permitted, (k) => k)
  const { readable, keys } = validateBody(input.content, permitted)
  if (!readable) invalid('body')
  if (codePurposes.has(input.sendType) && (!keys.has('code') || !keys.has('validityMinutes')))
    invalid('codeBody')
}
export function validateBody(html: string, permitted: string[]) {
  const doc = readMailHtml(html)
  if (hasToken(doc.head.textContent || '')) invalid('variables')
  const keys = new Set<string>()
  let readable = false
  function walk(node: Node, visible: boolean, witness: boolean, depth: number) {
    if (depth > 128) invalid('depth')
    if (node.nodeType === 3) {
      const value = node.textContent || ''
      textVariables(value, permitted, (k) => {
        if (visible && witness) keys.add(k)
        return k
      })
      readable ||= visible && !!value.trim()
    } else if (node.nodeType === 1) {
      const el = node as Element
      const attrs = sources.get(el) || {}
      const style = declarations(attrs.style || '')
      const hidden =
        'hidden' in attrs ||
        Object.entries(style).some(([p, v]) => {
          const value = v.toLowerCase().replace(/ *!important$/, '')
          return (
            (p === 'display' && value === 'none') ||
            (p === 'visibility' && /^(hidden|collapse)$/.test(value)) ||
            ([
              'opacity',
              'width',
              'height',
              'max-height',
              'max-width',
              'font-size',
              'line-height'
            ].includes(p) &&
              /^(?:0+(?:\.0+)?|\.0+)(?:%|[a-z]+)?$/.test(value))
          )
        })
      if (visible && !hidden && el.localName === 'img' && attrs.alt?.trim()) readable = true
      for (const child of Array.from(el.childNodes))
        walk(
          child,
          visible && !hidden,
          witness && el.localName !== 'a' && attrs['aria-hidden']?.toLowerCase() !== 'true',
          depth + 1
        )
    }
  }
  walk(doc.body, true, true, 0)
  return { readable, keys }
}
