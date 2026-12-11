import { shallowRef } from 'vue'

/** Pending proof stays only in this page's memory, never URLs or browser storage. */
export const pendingMfa = shallowRef<Api.Auth.LoginResponse | null>(null)
