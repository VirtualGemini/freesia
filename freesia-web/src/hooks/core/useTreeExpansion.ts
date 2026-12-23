import { computed, shallowRef, type Ref } from 'vue'

interface TreeRow<T> {
  id?: string
  children?: T[]
}

// Only IDs are state. Filtering or sorting may replace the row objects entirely.
export function useTreeExpansion<T extends TreeRow<T>>(rows: Ref<T[]>) {
  const index = computed(() => {
    const branches: string[] = []
    const stack = [...rows.value]
    let count = 0
    while (stack.length) {
      const row = stack.pop()!
      count++
      if (row.id && row.children?.length) {
        branches.push(row.id)
        stack.push(...row.children)
      }
    }
    return { branches, count }
  })
  const open = shallowRef(new Set<string>())
  const expandedKeys = computed(() => index.value.branches.filter((id) => open.value.has(id)))
  const isExpanded = computed(
    () => expandedKeys.value.length > 0 && expandedKeys.value.length === index.value.branches.length
  )
  function setExpanded(expanded: boolean) {
    open.value = new Set(expanded ? index.value.branches : [])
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
  const largeTree = computed(() => index.value.count > 64)
  return { expandedKeys, isExpanded, setExpanded, toggleExpand, changeBranch, largeTree }
}
