export interface TreeItem {
  id?: string
  children?: TreeItem[]
}

export function visibleRows<T extends TreeItem>(roots: T[], expanded: Set<string>) {
  const result: { row: T; depth: number; parent?: string }[] = []
  const stack = roots
    .map((row) => ({ row, depth: 0, parent: undefined as string | undefined }))
    .reverse()
  while (stack.length) {
    const entry = stack.pop()!
    result.push(entry)
    const { row, depth } = entry
    if (!row.id || !expanded.has(row.id) || !row.children) continue
    for (let i = row.children.length - 1; i >= 0; i--) {
      stack.push({ row: row.children[i] as T, depth: depth + 1, parent: row.id })
    }
  }
  return result
}

// These tables use single-line cells. Measure the actual row after each density/layout change.
export function rowWindow(length: number, top: number, height: number, size: number) {
  const first = Math.min(
    Math.max(0, Math.floor(top / size)),
    Math.max(0, length - Math.ceil(height / size))
  )
  const start = Math.max(first - 4, 0)
  const end = Math.min(first + Math.ceil(height / size) + 5, length)
  return { start, end, before: start * size, after: (length - end) * size }
}
