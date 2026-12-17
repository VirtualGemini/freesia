import { StorageConfig } from '@/utils/storage/storage-config'

function storageKey(accountId: string) {
  return StorageConfig.generateStorageKey(`recent-icons-${accountId}`)
}

export function recentIcons(accountId: string): string[] {
  if (!accountId) return []
  try {
    const raw: unknown = JSON.parse(localStorage.getItem(storageKey(accountId)) ?? '[]')
    if (Array.isArray(raw)) {
      const valid = raw.filter(
        (id): id is string => typeof id === 'string' && /^ri:[a-z0-9-]+$/.test(id)
      )
      return [...new Set(valid)].slice(0, 10)
    }
  } catch {
    // Private browsing or malformed data must not block icon selection.
  }
  return []
}

export function rememberIcon(accountId: string, icon: string) {
  if (!accountId) return
  const next = [icon, ...recentIcons(accountId).filter((id) => id !== icon)].slice(0, 10)
  try {
    localStorage.setItem(storageKey(accountId), JSON.stringify(next))
  } catch {
    // History is optional, including when storage is full.
  }
}
