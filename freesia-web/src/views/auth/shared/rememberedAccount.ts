import { StorageConfig } from '@/utils/storage/storage-config'

const key = StorageConfig.REMEMBERED_ACCOUNT_KEY

export function readRememberedAccount(): string {
  try {
    return localStorage.getItem(key) ?? ''
  } catch {
    return ''
  }
}

export function setRememberedAccount(identifier: string): void {
  try {
    if (identifier) localStorage.setItem(key, identifier)
    else localStorage.removeItem(key)
  } catch {
    // Browser storage is optional and must never block sign-in.
  }
}
