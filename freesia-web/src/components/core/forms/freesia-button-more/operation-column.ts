import { h } from 'vue'
import type { ColumnOption } from '@/types/component'
import FreesiaButtonMore, { type ButtonMoreItem } from './index.vue'

interface OperationOptions {
  available?: () => boolean
  pinRight?: () => boolean
}

/** Column visibility belongs to the table; each row still filters its own actions. */
export function operationColumn<Row>(
  label: string,
  actions: (row: Row) => ButtonMoreItem[],
  { available, pinRight }: OperationOptions = {}
): ColumnOption<Row> {
  return {
    prop: 'operation',
    label,
    width: 120,
    available,
    get fixed() {
      return pinRight && !pinRight() ? false : ('right' as const)
    },
    formatter: (row) => h(FreesiaButtonMore, { list: actions(row) })
  }
}
