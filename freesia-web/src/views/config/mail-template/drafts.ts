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
      const raw = storage.getItem(key(source, id))
      if (raw === null) return null
      try {
        return JSON.parse(raw)
      } catch {
        return invalid('draft')
      }
    },
    write(source: Source, id: string, value: unknown) {
      if (live()) storage.setItem(key(source, id), JSON.stringify(value))
    },
    remove(source: Source, id: string) {
      if (live()) storage.removeItem(key(source, id))
    }
  }
}
export function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}
