import { computed, shallowRef, type Ref } from 'vue'

interface TreeRow<T> {
  id?: string
  children?: T[]
}

// Only IDs are state. Filtering or sorting may replace the row objects entirely.
export function useTreeExpansion<T extends TreeRow<T>>(rows: Ref<T[]>) {
  const branches = computed(() => {
    const ids: string[] = []
    const stack = [...rows.value]
    while (stack.length) {
      const row = stack.pop()!
      if (row.id && row.children?.length) {
        ids.push(row.id)
        stack.push(...row.children)
      }
    }
    return ids
  })
  const open = shallowRef(new Set<string>())
  const expandedKeys = computed(() => branches.value.filter((id) => open.value.has(id)))
  const isExpanded = computed(
    () => expandedKeys.value.length > 0 && expandedKeys.value.length === branches.value.length
  )
  function setExpanded(expanded: boolean) {
    open.value = new Set(expanded ? branches.value : [])
  }
  function toggleExpand() {
    setExpanded(!isExpanded.value)
  }
  function changeBranch(row: T, expanded: boolean) {
    if (!row.id || open.value.has(row.id) === expanded) return
    const next = new Set(open.value)
    if (expanded) next.add(row.id)
    else next.delete(row.id)
    open.value = next
  }
  return { expandedKeys, isExpanded, setExpanded, toggleExpand, changeBranch }
}
