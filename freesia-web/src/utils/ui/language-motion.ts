import { nextTick } from 'vue'

const veil = 'freesia-translating'
const spark = 'freesia-ember'
let cancelMotion: (() => void) | undefined
let rendering: Set<string> | undefined

// Restrict the effect to actual translations, not dates or data updated in the same tick.
export function trackTranslation<T>(message: T): T {
  if (rendering && typeof message === 'string') rendering.add(message.trim())
  return message
}

// Vue patches interpolations in place, but replaces the child of a text-only label.
function changedLabels(records: MutationRecord[]) {
  const changed = new Map<Text, string>()
  for (const record of records) {
    const text = record.type === 'characterData' ? record.target : record.addedNodes[0]
    const old = record.oldValue ?? record.removedNodes[0]?.nodeValue
    if (text instanceof Text && old?.trim() && old !== text.data && !changed.has(text)) {
      changed.set(text, old)
    }
  }
  return changed
}

/** Observe only the locale render. Never replace Vue nodes, split controls or copy form values. */
export async function changeLanguageWithMotion(apply: () => void) {
  cancelMotion?.()
  if (
    document.hidden ||
    !window.CSS?.highlights ||
    !window.Highlight ||
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  ) {
    apply()
    return
  }
  const changes: MutationRecord[] = []
  const observer = new MutationObserver((records) => changes.push(...records))
  observer.observe(document.body, {
    subtree: true,
    childList: true,
    characterData: true,
    characterDataOldValue: true
  })
  const translated = new Set<string>()
  rendering = translated
  try {
    apply()
    await nextTick()
    changes.push(...observer.takeRecords())
  } finally {
    rendering = undefined
    observer.disconnect()
  }
  const labels: { text: Text; range: Range; edge: Range; value: string; ghost: HTMLElement }[] = []
  const ghosts = document.createElement('div')
  ghosts.setAttribute('aria-hidden', 'true')
  ghosts.className = 'freesia-language-ghosts'
  for (const [text, old] of changedLabels(changes)) {
    const el = text.parentElement
    if (
      !el?.isConnected ||
      !text.data.trim() ||
      (!translated.has(text.data.trim()) && !el.closest('.el-pagination')) ||
      el.closest('input,textarea,script,style,svg,[contenteditable],[aria-hidden="true"]')
    )
      continue
    const range = document.createRange()
    range.selectNodeContents(text)
    const box = range.getBoundingClientRect()
    if (
      !box.width ||
      box.bottom <= 0 ||
      box.top >= innerHeight ||
      box.right <= 0 ||
      box.left >= innerWidth
    )
      continue
    if (!el.checkVisibility?.({ opacityProperty: true, visibilityProperty: true })) continue
    const hit = document.elementFromPoint(
      Math.max(0, Math.min(innerWidth - 1, box.left + box.width / 2)),
      Math.max(0, Math.min(innerHeight - 1, box.top + box.height / 2))
    )
    if (!hit || !(el.contains(hit) || hit.contains(el))) continue
    const style = getComputedStyle(el)
    const ghost = document.createElement('span')
    ghost.textContent = old
    Object.assign(ghost.style, {
      font: style.font,
      letterSpacing: style.letterSpacing,
      color: style.color,
      left: `${box.left}px`,
      top: `${box.top}px`,
      lineHeight: `${parseFloat(style.fontSize) * 1.2}px`,
      maxWidth: `${Math.max(box.width, el.getBoundingClientRect().right - box.left)}px`
    })
    ghosts.append(ghost)
    labels.push({ text, range, edge: range.cloneRange(), value: text.data, ghost })
    if (labels.length === 100) break
  }
  if (!labels.length) return

  // One pair of highlights for the entire viewport. Move the text boundary, not the layout.
  document.body.append(ghosts)
  const registry = CSS.highlights as HighlightRegistry & Map<string, Highlight>
  registry.set(veil, new Highlight(...labels.map(({ range }) => range)))
  registry.set(spark, new Highlight(...labels.map(({ edge }) => edge)))
  let frame: number
  const events = new AbortController()
  function finish() {
    cancelAnimationFrame(frame)
    events.abort()
    ghosts.remove()
    registry.delete(veil)
    registry.delete(spark)
    cancelMotion = undefined
  }
  cancelMotion = finish
  for (const type of ['scroll', 'resize', 'pointerdown', 'keydown', 'visibilitychange']) {
    window.addEventListener(type, finish, { signal: events.signal, capture: true })
  }
  const start = performance.now()
  function draw(now: number) {
    const progress = Math.max(0, (now - start - 185) / 360)
    if (progress >= 1) return finish()
    for (const { text, range, edge, value, ghost } of labels) {
      if (!text.isConnected || text.data !== value) {
        ghost.remove()
        range.collapse()
        edge.collapse()
        continue
      }
      const length = value.length
      const offset = Math.floor(progress * (length + 1))
      const end = Math.min(offset + 1, length)
      edge.setStart(text, offset)
      edge.setEnd(text, progress ? end : 0)
      range.setStart(text, progress ? end : 0)
    }
    frame = requestAnimationFrame(draw)
  }
  draw(start)
}
