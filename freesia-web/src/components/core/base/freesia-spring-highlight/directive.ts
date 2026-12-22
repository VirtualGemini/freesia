import type { ObjectDirective } from 'vue'
import { highlightBox } from './track'

// Use the existing list as the track: no extra children in menus, grids or Sortable lists.
type Variant = 'background' | 'border' | 'underline'
const disabled = '.is-disabled, :disabled, [aria-disabled="true"]'

function createTrack(
  root: HTMLElement,
  selector: string,
  active: boolean,
  variant: Variant,
  sortable = false
) {
  let current: HTMLElement | undefined
  let dragging = false
  const events = new window.AbortController()
  const { signal } = events
  root.dataset.spring = variant

  function clear() {
    current = undefined
    delete root.dataset.springVisible
  }

  function place(item: HTMLElement | null, snap = false) {
    if (!item || dragging || item.matches(disabled)) return clear()
    if (current === item && !snap) return
    if (!item.offsetWidth) return clear()
    // Only changes of selection within the same group should animate.
    if (
      current &&
      (snap || !root.contains(current) || (!active && crossesDivider(current, item)))
    ) {
      clear()
    }
    const { x, y, width, height } = highlightBox(root, item)
    root.style.setProperty('--spring-x', x)
    root.style.setProperty('--spring-y', y)
    root.style.setProperty('--spring-width', width)
    root.style.setProperty('--spring-height', height)
    root.dataset.springVisible = ''
    current = item
  }

  function refresh(snap = false) {
    if (active) place(root.querySelector<HTMLElement>(selector), snap)
    else if (current && (snap || !root.contains(current) || current.matches(disabled))) clear()
  }

  if (!active) {
    root.addEventListener(
      'pointerover',
      (event) => {
        if (event.pointerType === 'touch') return clear()
        if (!(event.target instanceof Element)) return
        const item = event.target.closest<HTMLElement>(selector)
        if (item && item.closest('[data-spring]') !== root) return
        if (item) place(item)
        else if (event.target !== root) clear()
      },
      { signal }
    )
    root.addEventListener('pointerleave', clear, { signal })
    root.addEventListener('pointercancel', clear, { signal })
    root.addEventListener('keydown', clear, { signal, capture: true })
    if (sortable) {
      root.addEventListener(
        'start',
        () => {
          dragging = true
          clear()
        },
        { signal }
      )
      root.addEventListener(
        'end',
        () => {
          dragging = false
        },
        { signal }
      )
    }
  }

  const resize =
    typeof ResizeObserver === 'undefined'
      ? undefined
      : new ResizeObserver(() => {
          if (active || !root.offsetWidth) refresh(true)
          else if (current) place(current, true)
        })
  resize?.observe(root)
  refresh()
  return {
    refresh,
    stop() {
      events.abort()
      resize?.disconnect()
      clear()
      delete root.dataset.spring
      for (const name of ['x', 'y', 'width', 'height'])
        root.style.removeProperty(`--spring-${name}`)
    }
  }
}

function crossesDivider(from: HTMLElement, to: HTMLElement) {
  if (from.parentElement !== to.parentElement) return false
  const [first, last] =
    from.compareDocumentPosition(to) & Node.DOCUMENT_POSITION_FOLLOWING ? [from, to] : [to, from]
  for (let item: Element | null = first; item && item !== last; item = item.nextElementSibling) {
    if (item.matches('.has-line, [role="separator"]')) return true
  }
  return false
}

const tracks = new WeakMap<HTMLElement, ReturnType<typeof createTrack>>()

/** v-spring follows the pointer; .active follows the rendered selection, never the click. */
export const vSpring: ObjectDirective<HTMLElement, string | undefined> = {
  mounted(root, { value, modifiers }) {
    const variant = modifiers.underline ? 'underline' : modifiers.border ? 'border' : 'background'
    const active = !!modifiers.active || variant !== 'background'
    tracks.set(
      root,
      createTrack(
        root,
        value ?? (active ? ':scope > .is-active' : 'li'),
        active,
        variant,
        modifiers.sortable
      )
    )
  },
  updated(root) {
    tracks.get(root)?.refresh()
  },
  beforeUnmount(root) {
    tracks.get(root)?.stop()
    tracks.delete(root)
  }
}

// ElMenu owns its <ul> and may teleport nested lists. Scope each track to the
// actual parent, including collapsed and overflow menus, never to the page.
const menus = new WeakMap<HTMLElement, { track: ReturnType<typeof createTrack>; count: number }>()
export const vMenuSpring: ObjectDirective<HTMLElement> = {
  mounted(item) {
    const root = item.parentElement
    if (!root) return
    let group = menus.get(root)
    if (!group) {
      const popup = root.classList.contains('el-menu--popup')
      const horizontal = root.classList.contains('el-menu--horizontal')
      const selector = popup
        ? '.el-menu-item, .el-sub-menu__title'
        : horizontal || root.classList.contains('el-menu--collapse')
          ? ':scope > .is-active.el-menu-item, :scope > .is-active > .el-sub-menu__title'
          : ':scope > .is-active.el-menu-item'
      const track = createTrack(root, selector, !popup, horizontal ? 'underline' : 'background')
      group = { track, count: 0 }
      menus.set(root, group)
    }
    group.count++
  },
  updated(item) {
    if (item.parentElement) menus.get(item.parentElement)?.track.refresh()
  },
  beforeUnmount(item) {
    const root = item.parentElement
    const group = root && menus.get(root)
    if (!group || !root) return
    if (--group.count === 0) {
      group.track.stop()
      menus.delete(root)
    }
  }
}
