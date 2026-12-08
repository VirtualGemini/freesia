import { computed, onBeforeUnmount } from 'vue'
import { useAccountStore } from '@/store/modules/user'
import { browserSessionId, isSessionLoggingOut } from '@/utils/http/browser-session'
import { tabDrafts } from './drafts'

export function useMailOwner() {
  const account = useAccountStore()
  let session = ''
  return computed(() => {
    const current = browserSessionId.value
    if (current) session = current
    else if (!isSessionLoggingOut.value) session = ''
    return { account: account.activeUserId, session: account.activeUserId ? session : '' }
  })
}

export function useTabDrafts() {
  const owner = useMailOwner()
  const store = tabDrafts(window.sessionStorage, () => ({
    ...owner.value
  }))
  onBeforeUnmount(store.close)
  return store
}
