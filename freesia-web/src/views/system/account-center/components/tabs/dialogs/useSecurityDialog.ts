import { onBeforeUnmount, watch } from 'vue'
import { subscribeBrowserSession } from '@/utils/http/browser-session'

/** Invalidate requests immediately, but keep the last frame intact until the dialog has left. */
export function useSecurityDialog(
  visible: () => boolean,
  reset: () => void,
  close: () => void,
  stopTimers?: () => void
) {
  let generation = 0
  let afterLeave: (() => void) | undefined
  const invalidate = () => {
    generation++
    stopTimers?.()
  }
  const clear = () => {
    invalidate()
    afterLeave = undefined
    reset()
  }
  const dispose = watch(visible, (open) => (open ? clear() : invalidate()), { flush: 'sync' })
  const unsubscribe = subscribeBrowserSession(({ type }) => {
    if (type === 'credentials') return
    clear()
    if (visible()) close()
  })
  onBeforeUnmount(() => {
    dispose()
    unsubscribe()
    clear()
  })
  return {
    capture: () => generation,
    current: (value: number) => value === generation && visible(),
    finish(notify: () => void) {
      afterLeave = notify
      close()
    },
    closed() {
      if (visible()) return
      const notify = afterLeave
      clear()
      notify?.()
    }
  }
}
