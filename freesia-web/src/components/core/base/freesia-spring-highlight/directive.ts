import type { ObjectDirective } from 'vue'
import { highlightBox } from './track'

// Use the existing list as the track: no extra children in menus, grids or Sortable lists.
interface TrackOptions {
  variant?: 'background' | 'border' | 'underline' | 'table'
  active?: boolean
  sortable?: boolean
  restore?: () => HTMLElement | null
  measure?: typeof highlightBox
}
const disabled =
  '.is-disabled, :disabled, [aria-disabled="true"], .el-sub-menu.is-disabled > .el-sub-menu__title, ' +
  '[aria-disabled="true"] > .el-tree-node__content'

function createTrack(
  root: HTMLElement,
  selector: string,
  { active, variant = 'background', sortable, restore, measure = highlightBox }: TrackOptions = {}
) {
  let current: HTMLElement | undefined
  let hovering = false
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
      (snap ||
        !root.contains(current) ||
        (!active && variant !== 'table' && crossesDivider(current, item)))
    ) {
      clear()
    }
    const { x, y, width, height } = measure(root, item)
    root.style.setProperty('--spring-x', x)
    root.style.setProperty('--spring-y', y)
    root.style.setProperty('--spring-width', width)
    root.style.setProperty('--spring-height', height)
    root.dataset.springVisible = ''
    current = item
  }

  function refresh(snap = false) {
    if (current && hovering && root.contains(current) && !current.matches(disabled)) {
      if (snap) place(current, true)
      return
    }
    hovering = false
    place(active ? root.querySelector<HTMLElement>(selector) : (restore?.() ?? null), snap)
  }

  function leave() {
    hovering = false
    refresh()
  }

  if (!active) {
    root.addEventListener(
      'pointerover',
      (event) => {
        if (event.pointerType === 'touch') return leave()
        if (!(event.target instanceof Element)) return
        const item = event.target.closest<HTMLElement>(selector)
        if (item && item.closest('[data-spring]') !== root) return
        if (item) {
          if (item.matches(disabled)) return leave()
          place(item)
          hovering = current === item
          return
        }
        if (variant === 'table') return clear()
        if (restore) return
        // Keep the track alive across the gaps between tree nodes.
        if (
          event.target !== root &&
          !event.target.matches('.el-tree-node, .el-tree-node__children')
        )
          clear()
      },
      { signal }
    )
    root.addEventListener('pointerleave', leave, { signal })
    root.addEventListener('pointercancel', leave, { signal })
    root.addEventListener('keydown', leave, { signal, capture: true })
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
    typeof ResizeObserver === 'undefined' ? undefined : new ResizeObserver(() => refresh(true))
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

/** .active only follows selection; .restore returns to it after hover. */
export const vSpring: ObjectDirective<HTMLElement, string | undefined> = {
  mounted(root, { value, modifiers }) {
    const variant = modifiers.underline ? 'underline' : modifiers.border ? 'border' : 'background'
    const active = !!modifiers.active || variant !== 'background'
    tracks.set(
      root,
      createTrack(root, value ?? (active ? ':scope > .is-active' : 'li'), {
        active,
        variant,
        sortable: modifiers.sortable,
        restore: modifiers.restore ? () => root.querySelector<HTMLElement>('.is-active') : undefined
      })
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

// A collapsed menu's popup is teleported. Element Plus keeps its trigger open
// across the gap and while the pointer is inside the popup or a nested submenu.
function menuTarget(root: HTMLElement) {
  if (root.classList.contains('el-menu--collapse')) {
    const open = root.querySelector<HTMLElement>(
      ':scope > .el-sub-menu.is-opened > .el-sub-menu__title'
    )
    if (open) return open
  }
  return root.querySelector<HTMLElement>(
    '.el-menu-item.is-active, :scope > .el-sub-menu.is-active:not(.is-opened) > .el-sub-menu__title'
  )
}

// Follow the visible part of an opening or closing branch, not the hidden
// child's final position, which may still be underneath another menu item.
function menuBox(root: HTMLElement, item: HTMLElement) {
  const box = highlightBox(root, item)
  const inline = item.closest<HTMLElement>('.el-menu--vertical > .el-sub-menu > .el-menu--inline')
  const title = inline?.previousElementSibling
  if (inline && title && inline.clientHeight < inline.scrollHeight) {
    const top = title.getBoundingClientRect().top
    const offset = item.getBoundingClientRect().top - top
    box.y = `${parseFloat(box.y) - offset * (1 - inline.clientHeight / inline.scrollHeight)}px`
  }
  return box
}

// Inline submenus share the sidebar track. Teleported menus get their own track.
const menus = new WeakMap<HTMLElement, { track: ReturnType<typeof createTrack>; count: number }>()
export const vMenuSpring: ObjectDirective<HTMLElement> = {
  mounted(item) {
    const root = item.parentElement
    if (!root || root.classList.contains('el-menu--inline')) return
    let group = menus.get(root)
    if (!group) {
      const horizontal = root.classList.contains('el-menu--horizontal')
      const track = horizontal
        ? createTrack(
            root,
            ':scope > .is-active.el-menu-item, :scope > .is-active > .el-sub-menu__title',
            { active: true, variant: 'underline' }
          )
        : createTrack(root, '.el-menu-item, .el-sub-menu__title', {
            measure: menuBox,
            restore: () => menuTarget(root)
          })
      group = { track, count: 0 }
      menus.set(root, group)
    }
    group.count++
  },
  updated(item) {
    const root = item.closest<HTMLElement>('[data-spring]')
    if (root) menus.get(root)?.track.refresh()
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

// Element Plus owns these internal containers (including teleported popovers and
// dialog tables). Bind just the hovered track before the first pointerover bubbles.
export function setupElementSprings(doc: Document) {
  let active: { root: HTMLElement; track: ReturnType<typeof createTrack> } | undefined

  function stop() {
    active?.track.stop()
    active = undefined
  }

  function enter(event: PointerEvent) {
    if (event.pointerType === 'touch' || !(event.target instanceof Element)) return
    if (active && !active.root.isConnected) stop()
    if (active?.root.contains(event.target)) return
    const list = event.target.closest<HTMLElement>(
      '.el-select-dropdown__list, .el-table__body-wrapper .el-scrollbar__view'
    )
    if (!list) return
    stop()
    if (list.classList.contains('el-select-dropdown__list')) {
      const root = list.querySelector<HTMLElement>('.el-tree') ?? list
      const selector = root === list ? '.el-select-dropdown__item' : '.el-tree-node__content'
      active = { root, track: createTrack(root, selector) }
    } else {
      active = { root: list, track: createTrack(list, 'tr.el-table__row', { variant: 'table' }) }
    }
  }

  // Element Plus keeps .is-hovering on the last row after pointerleave. Leave the
  // empty track in place until keyboard navigation or another list takes over.
  doc.addEventListener('pointerover', enter, true)
  doc.addEventListener('keydown', stop, true)
  return () => {
    doc.removeEventListener('pointerover', enter, true)
    doc.removeEventListener('keydown', stop, true)
    stop()
  }
}
