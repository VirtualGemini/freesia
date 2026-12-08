import { onBeforeUnmount, ref, watch } from 'vue'
import { subscribeBrowserSession } from '@/utils/http/browser-session'

/** A dialog belongs to one stable browser session; refresh rotation does not clear its input. */
export function useSecurityDialog(visible: () => boolean, reset: () => void, close: () => void) {
  const generation = ref(0)
  const dispose = watch(
    visible,
    () => {
      generation.value++
      reset()
    },
    { flush: 'sync' }
  )
  const unsubscribe = subscribeBrowserSession(({ type }) => {
    if (type === 'credentials') return
    generation.value++
    reset()
    if (visible()) close()
  })
  onBeforeUnmount(() => {
    generation.value++
    reset()
    dispose()
    unsubscribe()
  })
  return {
    capture: () => generation.value,
    current: (value: number) => value === generation.value && visible()
  }
}
