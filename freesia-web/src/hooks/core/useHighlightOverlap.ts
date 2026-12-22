import { ref, shallowReactive, watch } from 'vue'

/** Keep the outgoing item highlighted until the sliding background covers half or less. */
export function useHighlightOverlap<Key extends string | number>(
  currentKey: () => Key | undefined
) {
  const highlightRef = ref<HTMLElement>()
  const highlightedItems = shallowReactive(new Map<Key, HTMLElement>())

  watch(
    currentKey,
    (target, _, onCleanup) => {
      const highlight = highlightRef.value
      if (target === undefined || !highlight) {
        highlightedItems.clear()
        return
      }
      if (highlightedItems.size < 2) return

      let frame: number
      const updateOverlap = () => {
        const bg = highlight.getBoundingClientRect()
        for (const [key, item] of highlightedItems) {
          if (key === target) continue
          const box = item.getBoundingClientRect()
          const width = Math.max(0, Math.min(bg.right, box.right) - Math.max(bg.left, box.left))
          const height = Math.max(0, Math.min(bg.bottom, box.bottom) - Math.max(bg.top, box.top))
          if (width * height <= box.width * box.height * 0.5) {
            highlightedItems.delete(key)
          }
        }
        if (highlightedItems.size > 1) frame = requestAnimationFrame(updateOverlap)
      }
      updateOverlap()
      onCleanup(() => cancelAnimationFrame(frame))
    },
    { flush: 'post' }
  )

  return { highlightRef, highlightedItems }
}
