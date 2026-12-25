import { createSharedComposable, useWindowSize } from '@vueuse/core'
import { readonly } from 'vue'

// Cached tabs and their nested forms share one resize/orientation subscription.
// VueUse releases it when the last consumer's scope is disposed.
export const useViewportSize = createSharedComposable(() => {
  const { width, height } = useWindowSize()
  return { width: readonly(width), height: readonly(height) }
})
