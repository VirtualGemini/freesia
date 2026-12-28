<template>
  <ElConfigProvider
    size="default"
    :locale="locales[language]"
    :z-index="3000"
    :card="{
      shadow: 'never'
    }"
  >
    <RecoveryCodesDialog
      v-if="pendingRecovery"
      :codes="pendingRecovery"
      requires-login
      @saved="finishRecovery"
    />
    <RouterView v-else />
  </ElConfigProvider>
</template>

<script setup lang="ts">
  import { until } from '@vueuse/core'
  import { useRouter } from 'vue-router'
  import { pendingRecovery } from './utils/http/pending-recovery'
  import RecoveryCodesDialog from './views/system/account-center/components/tabs/dialogs/RecoveryCodesDialog.vue'
  import { useI18n } from 'vue-i18n'
  import { confirmAction } from './utils/ui/confirm'
  import { observeWebUpdates } from './utils/sys/web-update'
  import { useEventListener } from '@vueuse/core'
  import { setupElementSprings } from './components/core/base/freesia-spring-highlight/directive'
  import { reportActivity } from './api/auth'
  import { observeActivity } from './utils/http/activity'
  import { captureSession } from './utils/http/browser-session'
  import { useAccountStore } from './store/modules/user'
  import zh from 'element-plus/es/locale/lang/zh-cn'
  import en from 'element-plus/es/locale/lang/en'
  import { mittBus, systemUpgrade } from './utils/sys'
  import { toggleTransition } from './utils/ui/animation'
  import { checkStorageCompatibility } from './utils/storage'
  import { initializeTheme } from './hooks/core/useTheme'

  import { brandImage, brandLanguage, brandText, published, product } from './config/product'
  import { useSettingStore } from './store/modules/setting'
  import { setPageTitle } from './utils/router'

  const accountStore = useAccountStore()
  const { language } = storeToRefs(accountStore)

  const locales = {
    zh: zh,
    en: en
  }

  const { t, locale } = useI18n()
  const router = useRouter()
  const settings = useSettingStore()
  watch(
    locale,
    (lang) => {
      brandLanguage.value = lang
    },
    { immediate: true, flush: 'sync' }
  )
  watchEffect(() => {
    const icon = document.querySelector<HTMLLinkElement>('link[rel="icon"]')
    if (icon) icon.href = brandImage('favicon', false) || brandImage('logo', settings.isDark)
    document
      .querySelector('meta[name="description"]')
      ?.setAttribute('content', brandText('meta') || product.description)
    setPageTitle(router.currentRoute.value)
  })
  watch(published, () => settings.setElementTheme(settings.systemThemeColor, 'saved'))
  const finishRecovery = async () => {
    await router.replace({ name: 'Login', query: { redirect: router.currentRoute.value.fullPath } })
    pendingRecovery.value = undefined
  }
  // Never carry one account's recovery codes into a fresh session in another tab.
  watch(
    () => accountStore.accessToken,
    (token) => {
      if (token) pendingRecovery.value = undefined
    }
  )
  const reload = () => window.location.reload()
  const stopUpdates = observeWebUpdates(import.meta.env.BASE_URL, async () => {
    if (pendingRecovery.value) await until(pendingRecovery).toBeUndefined()
    confirmAction(t('common.newBuildMessage'), t('common.newBuildTitle'), {
      confirmButtonText: t('common.confirmAction'),
      showCancelButton: false,
      customClass: 'freesia-update-prompt',
      closeOnHashChange: false
    }).then(reload, reload)
  })

  // Keep focus in the form until dismissal. Moving it on mousedown triggers blur validation
  // before the close click, while the dialog is still fully visible.
  useEventListener(document, 'mousedown', (event) => {
    if (event.button !== 0 || !(event.target instanceof Element)) return
    const dismiss = event.target.closest(
      '.el-dialog__headerbtn, .el-drawer__close-btn, :is(.el-dialog__footer, .el-drawer__footer) .el-button:not(.el-button--primary)'
    )
    const panel = dismiss?.closest('.el-dialog, .el-drawer')
    if (panel?.contains(document.activeElement) && document.activeElement?.closest('.el-form')) {
      event.preventDefault()
    }
  })

  const stopElementSprings = setupElementSprings(document)
  const activity = observeActivity(
    document,
    () => (accountStore.isLogin && !accountStore.isLock ? captureSession()?.sessionId : undefined),
    reportActivity
  )
  mittBus.on('screenUnlocked', activity.report)
  onUnmounted(() => {
    mittBus.off('screenUnlocked', activity.report)
    stopUpdates()
    stopElementSprings()
    activity.stop()
  })

  onBeforeMount(() => {
    toggleTransition(true)
    initializeTheme()
  })

  onMounted(() => {
    checkStorageCompatibility()
    toggleTransition(false)
    systemUpgrade()
  })
</script>
