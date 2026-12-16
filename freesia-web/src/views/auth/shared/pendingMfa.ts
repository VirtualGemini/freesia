import { shallowRef } from 'vue'

/** Pending proof stays only in this page's memory, never URLs or browser storage. */
export const pendingMfa = shallowRef<
  (Api.Auth.LoginResponse & { accountToRemember?: string; expiresAt: number }) | null
>(null)

// The login page consumes this reason once, after navigation.
export type MfaNotice = 'missingChallenge' | 'timeout' | 'sessionChanged'
export const mfaNotice = shallowRef<MfaNotice | null>(null)
