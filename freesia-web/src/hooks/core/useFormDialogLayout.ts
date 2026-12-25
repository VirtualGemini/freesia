import { computed } from 'vue'
import { useViewportSize } from './useViewportSize'

/** Two-column forms keep their desktop width cap and a 12px gutter on each side. */
export function useFormDialogLayout({ maxWidth = 920, mobileLabelWidth = 140 } = {}) {
  const { width } = useViewportSize()
  const singleColumn = computed(() => width.value <= 640)
  return {
    dialogWidth: `min(${maxWidth}px, calc(100% - 24px))`,
    formHalfSpan: computed(() => (singleColumn.value ? 24 : 12)),
    formLabelWidth: computed(() => (singleColumn.value ? `${mobileLabelWidth}px` : 'auto'))
  }
}
