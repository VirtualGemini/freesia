import { onDeactivated, onScopeDispose, shallowRef } from 'vue'

/** Competing actions on the same list must not open two overlays or replace each other's row. */
export function useOverlayPreparation<Action extends string>() {
  const preparing = shallowRef<Action>()
  let version = 0
  let disposed = false
  function cancel() {
    version++
    preparing.value = undefined
  }
  onDeactivated(cancel)
  onScopeDispose(() => {
    disposed = true
    cancel()
  })

  async function prepare(action: Action, load: (current: () => boolean) => Promise<void>) {
    if (disposed) return
    const request = ++version
    const current = () => request === version
    preparing.value = action
    try {
      await load(current)
    } finally {
      if (current()) preparing.value = undefined
    }
  }
  return { preparing, prepare, cancel }
}
