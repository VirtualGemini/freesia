import { shallowRef } from 'vue'

// Binding revokes the session before the user can save these one-time codes.
// Keep them in this tab's memory only, independent of the account page and persisted stores.
export const pendingRecovery = shallowRef<string[]>()
