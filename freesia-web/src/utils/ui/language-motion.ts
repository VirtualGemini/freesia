import { nextTick } from 'vue'

const reveal = 'data-language-reveal'
let cancelMotion: (() => void) | undefined
let rendering: Set<string> | undefined

// Restrict the effect to actual translations, not dates or data updated in the same tick.
export function trackTranslation<T>(message: T): T {
  if (rendering && typeof message === 'string') rendering.add(message.trim())
  return message
}

// Vue patches interpolations in place, but replaces the child of a text-only label.
function changedLabels(records: MutationRecord[]) {
  const changed = new Set<Text>()
  for (const record of records) {
    const text = record.type === 'characterData' ? record.target : record.addedNodes[0]
    const old = record.oldValue ?? record.removedNodes[0]?.nodeValue
    if (text instanceof Text && old?.trim() && old !== text.data) {
      changed.add(text)
    }
  }
  return changed
}

/** Observe only the locale render. Never replace Vue nodes, split controls or copy form values. */
export async function changeLanguageWithMotion(apply: () => void, enabled = true) {
  cancelMotion?.()
  if (
    !enabled ||
    document.hidden ||
    !window.HTMLElement.prototype.animate ||
    !window.CSS?.supports('background-clip', 'text') ||
    window.matchMedia('(prefers-reduced-motion: reduce), (forced-colors: active)').matches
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
  // Measure the final translation, not its container: a short label can be centered in a wide cell.
  const labels = new Map<HTMLElement, { left: number; width: number }>()
  for (const text of changedLabels(changes)) {
    const el = text.parentElement
    const value = text.data.trim()
    if (
      !el?.isConnected ||
      !value ||
      (!translated.has(value) && !el.closest('.el-pagination')) ||
      el.textContent?.trim() !== value ||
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
    // Never clip a control's own fill or override a custom text gradient.
    const style = getComputedStyle(el)
    if (style.backgroundImage !== 'none' || style.backgroundColor !== 'rgba(0, 0, 0, 0)') continue
    labels.set(el, { left: box.left - el.getBoundingClientRect().left, width: box.width })
    if (labels.size === 100) break
  }
  if (!labels.size) return

  // Slide a continuous gradient across the real glyphs. No old text, overlay or per-frame DOM edits.
  const animations: Animation[] = []
  for (const [el, { left, width }] of labels) {
    el.setAttribute(reveal, '')
    const size = `${3 * width}px 100%`
    animations.push(
      el.animate(
        [
          { backgroundSize: size, backgroundPositionX: `${left - 2 * width}px` },
          { backgroundSize: size, backgroundPositionX: `${left}px` }
        ],
        { duration: 1040, easing: 'cubic-bezier(0.25, 0.3, 0.45, 1)', fill: 'both' }
      )
    )
  }
  const events = new AbortController()
  function finish() {
    if (events.signal.aborted) return
    events.abort()
    for (const animation of animations) animation.cancel()
    for (const el of labels.keys()) el.removeAttribute(reveal)
    cancelMotion = undefined
  }
  cancelMotion = finish
  for (const type of ['scroll', 'resize', 'pointerdown', 'keydown', 'visibilitychange']) {
    window.addEventListener(type, finish, { signal: events.signal, capture: true })
  }
  void Promise.allSettled(animations.map((animation) => animation.finished)).then(finish)
}
