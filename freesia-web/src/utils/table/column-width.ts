import type { ColumnOption } from '@/types'

/** Headers outside the column factory (slots, trees and dialog tables). */
export function headerWidth(label: string, minimum = 80) {
  return textWidth([label], minimum, 600)
}

function textWidth(values: Iterable<string>, minimum: number, weight: number) {
  const fontSize =
    parseFloat(
      getComputedStyle(document.documentElement).getPropertyValue('--el-font-size-base')
    ) || 14
  const context = document.createElement('canvas').getContext('2d')
  if (context)
    context.font = `${weight} ${fontSize}px ${getComputedStyle(document.body).fontFamily}`
  let width = minimum
  for (const value of values) {
    if (!value) continue
    const text = context?.measureText(value).width ?? value.length * fontSize
    width = Math.max(width, Math.ceil(text) + 32)
  }
  return width
}

/** Measure plain text once per result set, not once per virtual table window. */
export function fitTextColumn<T>(
  columns: ColumnOption[],
  prop: keyof T & string,
  rows: T[],
  children?: (row: T) => T[] | undefined
) {
  function* values() {
    const stack = [...rows]
    while (stack.length) {
      const row = stack.pop()!
      yield String(row[prop] ?? '')
      const nested = children?.(row)
      if (nested) stack.push(...nested)
    }
  }
  return columns.map((column) =>
    column.prop === prop && rows.length
      ? { ...column, minWidth: textWidth(values(), Number(column.minWidth ?? 80), 400) }
      : column
  )
}

/** Read natural widths in one layout pass, including padding, sorting controls and formatted slots. */
export function measureColumns(root: HTMLElement, includeData: boolean) {
  const widths: number[] = []
  const measure = (row: HTMLTableRowElement) => {
    for (const cell of Array.from(row.cells)) {
      const inner = cell.querySelector<HTMLElement>(':scope > .cell')
      if (!inner || cell.colSpan !== 1) continue
      // Allow for borders and fractional font metrics.
      widths[cell.cellIndex] = Math.max(widths[cell.cellIndex] ?? 0, inner.offsetWidth + 2)
    }
  }
  root.classList.add('measuring-columns')
  try {
    root.querySelectorAll<HTMLTableRowElement>('.el-table__header > thead > tr').forEach(measure)
    if (includeData)
      root
        .querySelectorAll<HTMLTableRowElement>('.el-table__body > tbody > tr.el-table__row')
        .forEach(measure)
    return widths
  } finally {
    root.classList.remove('measuring-columns')
  }
}
