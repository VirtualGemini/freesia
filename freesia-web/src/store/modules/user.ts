/** Account/auth state is memory-only; persistence is a positive language allowlist. */
import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { useStorage } from '@vueuse/core'
import { LanguageEnum } from '@/enums/appEnum'
import { router } from '@/router'
import { createScreenLock } from './screen-lock'
import { useSettingStore } from './setting'
import { useWorktabStore } from './worktab'
import type { AppRouteRecord } from '@/types/router'
import { setPageTitle } from '@/utils/router'
import { resetRouterState } from '@/router/guards/beforeEach'
import { useMenuStore } from './menu'
import { StorageConfig } from '@/utils/storage/storage-config'
import { userPreferencesStorage } from '@/utils/storage/user-preferences'
import { fetchGetUserInfo, fetchLogout, fetchRefreshSession } from '@/api/auth'
import { applyDisplayPreferences } from '@/utils/time'
import { pendingRecovery } from '@/utils/http/pending-recovery'
import { HttpError, showError } from '@/utils/http/error'
import {
  browserAccessToken,
  captureSession,
  clearBrowserSession,
  isSameSession,
  SessionChangedError,
  subscribeBrowserSession
} from '@/utils/http/browser-session'
import i18n from '@/locales'
import { RoutesAlias } from '@/router/routesAlias'
import { clearSwrCache } from '@/hooks/core/useSwrCache'

export const useAccountStore = defineStore(
  'userStore',
  () => {
    // Old account-center snapshots are not an authenticated restore source.
    clearSwrCache()
    const language = ref(LanguageEnum.ZH)
    const timeZone = ref<string | null>(null)
    // This controls only the entry's visibility, not the account's selected time zone.
    const showTimeZone = useStorage('freesia-admin:show-time-zone', true)
    const isLogin = ref(false)
    const screen = createScreenLock()
    const info = ref<Partial<Api.Auth.AccountInfo>>({})
    const activeUserId = ref('')
    const isPostLoginNavigating = ref(false)
    const pendingDeletionLogin = ref<Partial<Api.Auth.LoginResponse> | null>(null)
    const searchHistory = ref<AppRouteRecord[]>([])
    const accessToken = browserAccessToken
    const sessionStatus = ref<'unknown' | 'restoring' | 'ready' | 'anonymous' | 'pending'>(
      'unknown'
    )
    let restoreFlight: Promise<void> | undefined
    let hydrationFlight: { key: string; promise: Promise<Api.Auth.AccountInfo> } | undefined
    let timeZoneRevision = 0
    let languageRevision = 0
    // This tab's worktabs retain their owner even when a sibling hydrates another
    // account and updates the shared browser-restart marker first.
    let worktabOwnerId = localStorage.getItem(StorageConfig.LAST_USER_ID_KEY) || ''

    const getAccountInfo = computed(() => info.value)
    const getUserInfo = getAccountInfo
    const canReadUserCache = computed(() => isLogin.value && !!activeUserId.value)
    const getSettingState = computed(() => useSettingStore().$state)
    const getWorktabState = computed(() => useWorktabStore().$state)

    const setAccountInfo = (newInfo: Partial<Api.Auth.AccountInfo>) => {
      info.value = { ...info.value, ...newInfo }
      if ('timeZone' in newInfo) setTimeZone(newInfo.timeZone ?? null)
    }
    const setProfileInfo = (profile: Api.Profile.Detail) => {
      if (profile.accountId !== activeUserId.value) return
      setAccountInfo({
        accountId: profile.accountId,
        userName: profile.userName,
        email: profile.email ?? '',
        phone: profile.phone ?? undefined,
        avatar: profile.avatar ?? undefined,
        nickname: profile.nickname
      })
    }
    const setTimeZone = (value: string | null) => {
      timeZoneRevision++
      timeZone.value = value
      info.value.timeZone = value
      applyDisplayPreferences(value, language.value)
    }
    const setUserInfo = setAccountInfo
    const setLoginStatus = (status: boolean) => {
      isLogin.value = status
    }
    const setLanguage = (lang: LanguageEnum) => {
      languageRevision++
      language.value = lang
      if (info.value.accountId) info.value.language = lang
      applyDisplayPreferences(timeZone.value, lang)
      setPageTitle(router.currentRoute.value)
    }
    const setSearchHistory = (list: AppRouteRecord[]) => {
      searchHistory.value = list
    }
    // Compatibility with existing optional auth screens: only accept an already-issued
    // in-memory credential. A string/snapshot can never create a browser session.
    const setToken = (token: string) => {
      if (captureSession()?.token !== token) throw new SessionChangedError()
    }
    const setPostLoginNavigating = (status: boolean) => {
      isPostLoginNavigating.value = status
    }
    const setPendingDeletionLogin = (payload: Partial<Api.Auth.LoginResponse> | null) => {
      pendingDeletionLogin.value = payload
    }

    const rememberWorktabOwner = () => {
      if (info.value.accountId) {
        worktabOwnerId = info.value.accountId
      }
    }
    const checkAndClearWorktabs = () => {
      const current = info.value.accountId
      if (!current) return
      // Unknown legacy ownership is not a reason to expose another account's worktabs.
      if (worktabOwnerId !== current) {
        clearMailEditorDrafts()
        useWorktabStore().clearAll()
      }
      worktabOwnerId = current
      // Retain ownership across browser restart, not just explicit logout.
      localStorage.setItem(StorageConfig.LAST_USER_ID_KEY, current)
    }

    const hydrateAccountInfo = async (options?: { force?: boolean }) => {
      const snapshot = captureSession()
      if (!snapshot) throw new SessionChangedError()
      if (!options?.force && info.value.accountId && activeUserId.value) {
        return info.value as Api.Auth.AccountInfo
      }
      const key = `${snapshot.epoch}:${snapshot.sessionId}`
      if (hydrationFlight?.key === key) return hydrationFlight.promise
      const timeZoneAtStart = timeZoneRevision
      const languageAtStart = languageRevision
      const promise = (async () => {
        const data = await fetchGetUserInfo()
        if (!isSameSession(snapshot)) throw new SessionChangedError()
        info.value = data
        if (timeZoneRevision === timeZoneAtStart) setTimeZone(data.timeZone ?? null)
        else info.value.timeZone = timeZone.value
        const unchangedLanguage = languageRevision === languageAtStart
        if (!unchangedLanguage) info.value.language = language.value
        screen.restore(snapshot.sessionId)
        activeUserId.value = data.accountId
        checkAndClearWorktabs()
        const remoteLang = data.language as LanguageEnum | undefined
        if (unchangedLanguage && remoteLang && Object.values(LanguageEnum).includes(remoteLang)) {
          const locale = i18n.global.locale
          if (typeof locale === 'string') i18n.global.locale = remoteLang
          else locale.value = remoteLang
          setLanguage(remoteLang)
        }
        return info.value as Api.Auth.AccountInfo
      })()
      hydrationFlight = { key, promise }
      try {
        return await promise
      } finally {
        if (hydrationFlight?.promise === promise) hydrationFlight = undefined
      }
    }
    const hydrateUserInfo = hydrateAccountInfo

    const clearLocalState = () => {
      rememberWorktabOwner()
      isLogin.value = false
      info.value = {}
      setTimeZone(null)
      activeUserId.value = ''
      screen.clear()
      isPostLoginNavigating.value = false
      pendingDeletionLogin.value = null
      searchHistory.value = []
      clearSwrCache()
      sessionStorage.removeItem('iframeRoutes')
      clearMailEditorDrafts()
      useMenuStore().setHomePath('')
      resetRouterState(0)
    }
    const clearAuthState = () => clearBrowserSession()

    const restoreSession = async () => {
      if (sessionStatus.value === 'ready' || sessionStatus.value === 'anonymous') return
      if (restoreFlight) return restoreFlight
      const promise = (async () => {
        sessionStatus.value = 'restoring'
        try {
          const restored = await fetchRefreshSession()
          if (!restored) {
            sessionStatus.value = 'anonymous'
            return
          }
          await hydrateAccountInfo({ force: true })
          if (!isSameSession(restored)) throw new SessionChangedError()
          isLogin.value = true
          sessionStatus.value = 'ready'
        } catch (error) {
          if (sessionStatus.value !== 'anonymous') sessionStatus.value = 'pending'
          throw error
        }
      })()
      restoreFlight = promise
      try {
        await promise
      } finally {
        if (restoreFlight === promise) restoreFlight = undefined
      }
    }

    const logOut = async (options?: { remote?: boolean; broadcast?: boolean }) => {
      if (options?.remote === false) {
        clearBrowserSession()
        return true
      }
      try {
        return await fetchLogout()
      } catch (error) {
        // Retain account/page/input on remote failure; never report successful logout.
        if (error instanceof HttpError) showError(error)
        return false
      }
    }

    subscribeBrowserSession(({ type, peer }) => {
      if (type === 'logout') {
        const hadContext = isLogin.value || !!activeUserId.value || !!info.value.accountId
        clearLocalState()
        sessionStatus.value = 'anonymous'
        if (
          hadContext &&
          !pendingRecovery.value &&
          router.currentRoute.value.path !== RoutesAlias.Login
        ) {
          void router.push({
            name: 'Login',
            query: { redirect: router.currentRoute.value.fullPath }
          })
        }
      } else if (type === 'boundary') {
        clearLocalState()
        sessionStatus.value = 'unknown'
      } else if (peer && !activeUserId.value && sessionStatus.value !== 'restoring') {
        // A peer login is not a persisted identity snapshot: re-read account + permissions.
        const snapshot = captureSession()
        if (!snapshot) return
        sessionStatus.value = 'pending'
        void hydrateAccountInfo({ force: true })
          .then(() => {
            if (!isSameSession(snapshot)) return
            isLogin.value = true
            sessionStatus.value = 'ready'
            // Re-enter the route guard to fetch navigation and revalidate worktabs/permissions.
            return router.replace(router.currentRoute.value.fullPath)
          })
          .catch(() => {
            /* Pending context remains recoverable; never fake logout. */
          })
      }
    })

    return {
      language,
      timeZone,
      showTimeZone,
      isLogin,
      isLock: screen.isLock,
      info,
      activeUserId,
      isPostLoginNavigating,
      pendingDeletionLogin,
      searchHistory,
      accessToken,
      sessionStatus,
      getAccountInfo,
      getUserInfo,
      canReadUserCache,
      getSettingState,
      getWorktabState,
      setAccountInfo,
      setProfileInfo,
      setTimeZone,
      setUserInfo,
      setLoginStatus,
      setLanguage,
      setSearchHistory,
      lockScreen: screen.lock,
      unlockScreen: screen.unlock,
      setToken,
      hydrateAccountInfo,
      hydrateUserInfo,
      clearAuthState,
      setPostLoginNavigating,
      setPendingDeletionLogin,
      logOut,
      checkAndClearWorktabs,
      restoreSession
    }
  },
  {
    persist: {
      key: 'user',
      storage: userPreferencesStorage,
      pick: ['language']
    }
  }
)

// Do not clear the whole tab: other application state has a separate lifetime.
function clearMailEditorDrafts() {
  for (let i = sessionStorage.length - 1; i >= 0; i--) {
    const key = sessionStorage.key(i)
    if (key?.startsWith('freesia:mail-template:')) sessionStorage.removeItem(key)
  }
}

export const useUserStore = useAccountStore
