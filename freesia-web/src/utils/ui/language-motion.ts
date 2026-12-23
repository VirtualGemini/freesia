import { nextTick } from 'vue'

const reveal = 'data-language-reveal'
let cancelMotion: (() => void) | undefined
let revision = 0

const skip =
  'script,style,svg,canvas,iframe,select,[contenteditable],[data-language-static],.freesia-svg-icon,.el-icon,.iconfont'

// Read the final layout once. Reject whole subtrees, including clipped rows, before measuring glyphs.
function visibleLabels() {
  const labels = new Map<HTMLElement, { left: number; width: number; centerOffset?: number }>()
  const range = document.createRange()
  const bounds = { left: 0, top: 0, right: innerWidth, bottom: innerHeight }
  function intersect(a: typeof bounds, b: typeof bounds) {
    const left = Math.max(a.left, b.left),
      right = Math.min(a.right, b.right)
    const top = Math.max(a.top, b.top),
      bottom = Math.min(a.bottom, b.bottom)
    return left < right && top < bottom ? { left, right, top, bottom } : null
  }
  function visit(el: HTMLElement, clip: typeof bounds) {
    if (el.matches(skip)) return
    const style = getComputedStyle(el)
    if (style.display === 'none' || style.opacity === '0' || style.visibility === 'hidden') return
    if (style.position === 'fixed') clip = bounds
    const rect = el.getBoundingClientRect()
    if (style.overflowX !== 'visible' || style.overflowY !== 'visible' || el.matches('tr')) {
      const clipped = intersect(clip, rect)
      if (!clipped) return
      clip = clipped
    }
    function add(box: DOMRect) {
      if (!intersect(clip, box)) return
      // Ancestor clipping decides eligibility, not sweep width. A partially visible
      // label can move into view, but text beyond its own ellipsis stays clipped.
      const start = Math.max(0, box.left - rect.left)
      const end = Math.min(rect.width, box.right - rect.left)
      if (end <= start) return
      const previous = labels.get(el)
      const left = previous ? Math.min(previous.left, start) : start
      const right = previous ? Math.max(previous.left + previous.width, end) : end
      const centered = style.display.includes('flex')
        ? style.justifyContent === 'center'
        : style.textAlign === 'center'
      labels.set(el, {
        left,
        width: right - left,
        centerOffset: centered ? (left + right - rect.width) / 2 : undefined
      })
    }
    if (el.matches('input,textarea')) {
      // Native glyphs only: never inspect values, clone controls or expose secrets.
      if (
        el.matches(
          'input:is([type=text],[type=email],[type=search],[type=number],:not([type])),textarea,input[type=password]:placeholder-shown'
        ) &&
        !el.matches('[autocomplete=one-time-code]') &&
        style.backgroundColor === 'rgba(0, 0, 0, 0)' &&
        style.backgroundImage === 'none'
      )
        add(rect)
      return
    }
    for (const child of Array.from(el.childNodes)) {
      if (child instanceof window.HTMLElement) visit(child, clip)
      else if (child instanceof Text && child.data.trim()) {
        range.selectNodeContents(child)
        add(range.getBoundingClientRect())
      }
    }
  }
  visit(document.body, bounds)
  return labels
}

/** Animate native glyphs only after Vue has committed the final language and layout. */
export async function changeLanguageWithMotion(apply: () => void, enabled = true) {
  const current = ++revision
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
  apply()
  await nextTick()
  // Table column measurements can queue another Vue patch in a post-flush hook.
  await nextTick()
  if (current !== revision || document.hidden) return
  const labels = visibleLabels()
  if (!labels.size) return

  // Slide a continuous gradient across the real glyphs. No old text, overlay or per-frame DOM edits.
  const animations: Animation[] = []
  for (const [el, { left, width, centerOffset }] of labels) {
    el.setAttribute(reveal, '')
    const size = `${3 * width}px 100%`
    // Percentage positions track the remaining space (box minus background).
    // Centered counts must follow their columns as Element Plus finishes sizing.
    const start =
      centerOffset === undefined ? `${left - 2 * width}px` : `calc(50% - ${width - centerOffset}px)`
    const end = centerOffset === undefined ? `${left}px` : `calc(50% + ${width + centerOffset}px)`
    animations.push(
      el.animate(
        [
          { backgroundSize: size, backgroundPositionX: start },
          { backgroundSize: size, backgroundPositionX: end }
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
  // Nested scrollers can reposition automatically when translations change width.
  window.addEventListener('scroll', finish, { signal: events.signal })
  for (const type of ['resize', 'pointerdown', 'keydown', 'input', 'visibilitychange']) {
    window.addEventListener(type, finish, { signal: events.signal, capture: true })
  }
  void Promise.allSettled(animations.map((animation) => animation.finished)).then(finish)
}
