/** Headers outside the column factory (slots, trees and dialog tables). */
export function headerWidth(label: string, minimum = 80) {
  const fontSize =
    parseFloat(
      getComputedStyle(document.documentElement).getPropertyValue('--el-font-size-base')
    ) || 14
  const context = document.createElement('canvas').getContext('2d')
  if (context) context.font = `600 ${fontSize}px ${getComputedStyle(document.body).fontFamily}`
  const text = context?.measureText(label).width ?? label.length * fontSize
  return Math.max(minimum, Math.ceil(text) + 32)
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
