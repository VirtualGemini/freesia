import { computed, shallowRef } from 'vue'
import type { SortOrder } from '@/types/common'

interface TreeSort {
  prop: string
  order: SortOrder | null
}

/** Element Plus only sorts root rows. Sort each sibling list without changing the source tree. */
export function useTreeSort<T extends { children?: T[] }>(
  rows: () => T[],
  value: (row: T, prop: string) => number
) {
  const sort = shallowRef<TreeSort>({ prop: '', order: null })

  function handleSortChange({ prop, order }: TreeSort) {
    sort.value = { prop, order }
  }

  const sortedRows = computed(() => {
    const { prop, order } = sort.value
    if (!order) return rows()
    const direction = order === 'ascending' ? 1 : -1
    function sortSiblings(nodes: T[]): T[] {
      return nodes
        .map((node) =>
          node.children?.length ? { ...node, children: sortSiblings(node.children) } : node
        )
        .sort((a, b) => direction * (value(a, prop) - value(b, prop)))
    }
    return sortSiblings(rows())
  })

  return { sortedRows, handleSortChange }
}
