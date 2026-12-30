import { computed, onScopeDispose, shallowRef, watch, type Ref } from 'vue'

/** A falsy scope disables reads. A new scope must never inherit the previous view's options. */
export function useFilterOptions<T>(
  scope: Readonly<Ref<boolean | string>>,
  visible: Readonly<Ref<boolean>>,
  load: () => Promise<T>
) {
  const options = shallowRef<T>()
  const pending = shallowRef<Promise<T>>()
  const loading = computed(() => !!pending.value && options.value === undefined)
  let disposed = false

  function invalidate() {
    pending.value = undefined
    options.value = undefined
  }

  async function refresh() {
    if (disposed) return
    if (!scope.value || !visible.value) return invalidate()
    if (pending.value) return
    const request = load()
    pending.value = request
    const result = await request.catch(() => undefined)
    if (pending.value !== request) return
    pending.value = undefined
    options.value = result
  }

  // An in-flight read started before a write cannot describe the new options.
  function refreshAfterWrite() {
    invalidate()
    return refresh()
  }

  // A toggle can reuse an in-flight or completed read; a hidden refresh cannot.
  watch(
    [scope, visible],
    ([current, open], [previous]) => {
      if (current !== previous) invalidate()
      if (current && open && options.value === undefined) void refresh()
    },
    { immediate: true, flush: 'sync' }
  )
  onScopeDispose(() => {
    disposed = true
    invalidate()
  })
  return { options, loading, refresh, refreshAfterWrite }
}
