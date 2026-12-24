import type { Organization } from '@/api/organization'

export function organizationPath(nodes: Organization[], id?: string | null): Organization[] {
  if (!id) return []
  for (const node of nodes) {
    if (node.id === id) return [node]
    const path = organizationPath(node.children ?? [], id)
    if (path.length) return [node, ...path]
  }
  return []
}
