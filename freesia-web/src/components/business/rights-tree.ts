export interface Right {
  id: string
  name?: string
  title?: string
  titleI18n?: Record<string, string>
  menuType?: string
  children?: Right[]
}

export function indexRights(roots: Right[]) {
  const parents = new Map<string, Right>()
  const nodes: Right[] = []
  const stack = [...roots]
  while (stack.length) {
    const node = stack.pop()!
    nodes.push(node)
    for (const child of node.children ?? []) {
      parents.set(child.id, node)
      stack.push(child)
    }
  }
  return { nodes, parents }
}

// Apply an explicit checkbox action to its branch only. Never infer new descendants on restore.
export function checkBranch(
  row: Right,
  checked: boolean,
  ids: string[],
  parents: Map<string, Right>
) {
  const next = new Set(ids)
  const stack = [row]
  while (stack.length) {
    const node = stack.pop()!
    if (checked) next.add(node.id)
    else next.delete(node.id)
    if (node.children) stack.push(...node.children)
  }
  let parent = parents.get(row.id)
  while (parent) {
    if (parent.children?.every((child) => next.has(child.id))) next.add(parent.id)
    else next.delete(parent.id)
    parent = parents.get(parent.id)
  }
  return [...next]
}

export function partialRights(nodes: Right[], checked: Set<string>) {
  const partial = new Set<string>()
  for (let i = nodes.length - 1; i >= 0; i--) {
    const node = nodes[i]
    if (
      !checked.has(node.id) &&
      node.children?.some((child) => checked.has(child.id) || partial.has(child.id))
    )
      partial.add(node.id)
  }
  return partial
}
