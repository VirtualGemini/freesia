import { onScopeDispose, shallowRef, watch, type Ref } from 'vue'
import type { LogOptions } from '@/api/log'

interface LogFilterOptions extends Partial<LogOptions> {
  httpStatuses?: number[]
}

export type LogFilterSelect = ReturnType<typeof useLogOptions>['select']

export function useLogOptions(
  active: Readonly<Ref<boolean>>,
  visible: Readonly<Ref<boolean>>,
  load: () => Promise<LogFilterOptions>
) {
  const options = shallowRef<LogFilterOptions>()
  const pending = shallowRef<Promise<LogFilterOptions>>()
  let disposed = false

  function invalidate() {
    pending.value = undefined
    options.value = undefined
  }

  async function refresh() {
    if (disposed) return
    if (!active.value || !visible.value) return invalidate()
    if (pending.value) return
    const request = load()
    pending.value = request
    const result = await request.catch(() => undefined)
    if (pending.value !== request) return
    pending.value = undefined
    options.value = result
  }

  // A toggle can reuse an in-flight or completed read; a hidden refresh cannot.
  watch(
    [active, visible],
    ([allowed, open]) => {
      if (!allowed) invalidate()
      else if (open && !options.value) void refresh()
    },
    { immediate: true, flush: 'sync' }
  )
  onScopeDispose(() => {
    disposed = true
    invalidate()
  })

  function select(field: keyof LogFilterOptions) {
    return {
      options: (options.value?.[field] ?? []).map((value) => ({ label: String(value), value })),
      loading: !!pending.value && !options.value,
      clearable: true,
      filterable: true
    }
  }
  return { select, refresh }
}
