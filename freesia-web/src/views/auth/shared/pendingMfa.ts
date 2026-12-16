import { shallowRef } from 'vue'

/** Pending proof stays only in this page's memory, never URLs or browser storage. */
export const pendingMfa = shallowRef<
  (Api.Auth.LoginResponse & { accountToRemember?: string; expiresAt: number }) | null
>(null)

// Keep the reason on the login form until dismissal or the next attempt, not in the URL.
export type MfaNotice = 'missingChallenge' | 'timeout' | 'sessionChanged'
export const mfaNotice = shallowRef<MfaNotice | null>(null)
