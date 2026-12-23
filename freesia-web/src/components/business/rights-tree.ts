export interface Right {
  id: string
  name?: string
  title?: string
  titleI18n?: Record<string, string>
  menuType?: string
  authMark?: string | null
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
  parents: Map<string, Right>,
  partial: ReadonlySet<string>
) {
  const next = new Set(ids)
  const stack = [row]
  while (stack.length) {
    const node = stack.pop()!
    if (checked) next.add(node.id)
    else next.delete(node.id)
    if (node.children) stack.push(...node.children)
  }
  // Only the clicked path changes. Reuse the rendered state for untouched siblings.
  let child = row
  let any = checked
  let all = checked
  let parent = parents.get(row.id)
  while (parent) {
    if (parent.menuType === 'menu') {
      for (const sibling of parent.children ?? []) {
        if (sibling.id === child.id) continue
        const selected = next.has(sibling.id)
        const mixed = partial.has(sibling.id)
        any ||= selected || mixed
        all &&= selected && !mixed
      }
      // A partial path carries navigation, never a new independent action.
      if (!any) next.delete(parent.id)
      else if (!parent.authMark || all) next.add(parent.id)
    } else if (!checked) {
      // Organizations never gain a grant from their children.
      next.delete(parent.id)
    }
    child = parent
    parent = parents.get(parent.id)
  }
  return [...next]
}

export function partialRights(nodes: Right[], checked: Set<string>) {
  const partial = new Set<string>()
  for (let i = nodes.length - 1; i >= 0; i--) {
    const node = nodes[i]
    const granted = checked.has(node.id)
    if (granted && node.menuType !== 'menu') continue
    if (
      node.children?.some((child) => partial.has(child.id) || checked.has(child.id) !== granted)
    ) {
      partial.add(node.id)
    }
  }
  return partial
}
