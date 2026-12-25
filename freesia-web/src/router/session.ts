import { watch } from 'vue'
import type { Router } from 'vue-router'
import { currentLanguage } from '@/locales'
import { useAccountStore } from '@/store/modules/user'
import {
  captureSession,
  isSameSession,
  subscribeBrowserSession
} from '@/utils/http/browser-session'
import { pendingRecovery } from '@/utils/http/pending-recovery'
import { setPageTitle } from '@/utils/router'
import { resetRouterState } from './guards/beforeEach'
import { RoutesAlias } from './routesAlias'

/** Own the browser session's route effects for exactly one app lifetime. */
export function bindSessionNavigation(router: Router) {
  const account = useAccountStore()
  const stopTitle = watch(currentLanguage, () => setPageTitle(router.currentRoute.value), {
    flush: 'sync'
  })
  const unsubscribe = subscribeBrowserSession(({ type, peer }) => {
    if (type === 'credentials') {
      const snapshot = peer && captureSession()
      if (!snapshot) return
      void account
        .restorePeerSession()
        .then((ready) => {
          if (ready && isSameSession(snapshot))
            return router.replace({
              path: router.currentRoute.value.path,
              query: router.currentRoute.value.query,
              hash: router.currentRoute.value.hash,
              force: true
            })
        })
        .catch(() => {
          // A pending context remains recoverable; never simulate logout on a network failure.
        })
      return
    }
    const hadContext = account.isLogin || !!account.activeUserId || !!account.info.accountId
    account.endSession(type === 'logout' ? 'anonymous' : 'unknown')
    // Synchronous: a delayed reset could erase the next login's navigation.
    resetRouterState()
    const route = router.currentRoute.value
    if (
      type === 'logout' &&
      hadContext &&
      !pendingRecovery.value &&
      route.path !== RoutesAlias.Login
    ) {
      void router.push({ name: 'Login', query: { redirect: route.fullPath } })
    }
  })
  return () => {
    stopTitle()
    unsubscribe()
  }
}
