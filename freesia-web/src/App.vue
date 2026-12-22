<template>
  <ElConfigProvider
    size="default"
    :locale="locales[language]"
    :z-index="3000"
    :card="{
      shadow: 'never'
    }"
  >
    <RouterView></RouterView>
  </ElConfigProvider>
</template>

<script setup lang="ts">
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

  const accountStore = useAccountStore()
  const { language } = storeToRefs(accountStore)

  const locales = {
    zh: zh,
    en: en
  }

  const stopElementSprings = setupElementSprings(document)
  const activity = observeActivity(
    document,
    () => (accountStore.isLogin && !accountStore.isLock ? captureSession()?.sessionId : undefined),
    reportActivity
  )
  mittBus.on('screenUnlocked', activity.report)
  onUnmounted(() => {
    mittBus.off('screenUnlocked', activity.report)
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
