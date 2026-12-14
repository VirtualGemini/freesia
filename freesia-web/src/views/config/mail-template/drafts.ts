import { invalid } from './template-content'
export const DRAFT_PREFIX = 'freesia:mail-template:'
type Source = 'create-editor' | 'editor' | 'copy-editor' | 'session' | 'create' | 'copy' | 'edit'
interface Owner {
  account: string
  session: string
}
export function tabDrafts(
  storage: Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>,
  current: () => Owner
) {
  const owner = { ...current() }
  let open = true
  // A draft we could not read must not be overwritten or removed by an autosave.
  const unread = new Set<string>()
  const live = () => {
    const now = current()
    return (
      open &&
      !!owner.account &&
      !!owner.session &&
      owner.account === now.account &&
      owner.session === now.session
    )
  }
  const key = (source: Source, id: string) =>
    DRAFT_PREFIX + [owner.account, owner.session, source, id].map(encodeURIComponent).join(':')
  return {
    live,
    close() {
      open = false
    },
    read(source: Source, id: string): unknown {
      if (!live()) return null
      const slot = key(source, id)
      try {
        const raw = storage.getItem(slot)
        const value = raw === null ? null : JSON.parse(raw)
        unread.delete(slot)
        return value
      } catch {
        unread.add(slot)
        return invalid('draft')
      }
    },
    write(source: Source, id: string, value: unknown) {
      const slot = key(source, id)
      if (live() && !unread.has(slot)) storage.setItem(slot, JSON.stringify(value))
    },
    remove(source: Source, id: string) {
      const slot = key(source, id)
      if (live() && !unread.has(slot)) storage.removeItem(slot)
    }
  }
}
export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
