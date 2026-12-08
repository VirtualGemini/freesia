<template>
  <div>
    <SectionTitle :title="$t('setting.basics.title')" class="mt-10" />
    <SettingItem
      :config="timeZoneConfig"
      :model-value="accountStore.showTimeZone"
      @change="accountStore.showTimeZone = Boolean($event)"
    />
    <SettingItem
      v-for="config in basicSettingsConfig"
      :key="config.key"
      :config="config"
      :model-value="getSettingValue(config.key)"
      @change="handleSettingChange(config.handler, $event)"
    />
  </div>
</template>

<script setup lang="ts">
  import { logger } from '@/utils/sys/logger'
  import SectionTitle from './SectionTitle.vue'
  import SettingItem from './SettingItem.vue'
  import { useSettingStore } from '@/store/modules/setting'
  import { useSettingsConfig } from '../composables/useSettingsConfig'
  import { useSettingsHandlers } from '../composables/useSettingsHandlers'
  import { storeToRefs } from 'pinia'
  import { computed } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { useAccountStore } from '@/store/modules/user'

  const settingStore = useSettingStore()
  const accountStore = useAccountStore()
  const { t } = useI18n({
    useScope: 'local',
    messages: {
      zh: { timeZoneEntry: '显示时区选择' },
      en: { timeZoneEntry: 'Show time zone selection' }
    }
  })
  const timeZoneConfig = computed(() => ({
    key: 'showTimeZone',
    label: t('timeZoneEntry'),
    type: 'switch' as const,
    handler: 'timeZone'
  }))
  const { basicSettingsConfig } = useSettingsConfig()
  const { basicHandlers } = useSettingsHandlers()

  // 获取store的响应式状态
  const {
    uniqueOpened,
    showMenuButton,
    showFastEnter,
    showRefreshButton,
    showCrumbs,
    showWorkTab,
    showLanguage,
    showNprogress,
    colorWeak,
    watermarkVisible,
    menuOpenWidth,
    tabStyle,
    pageTransition,
    customRadius
  } = storeToRefs(settingStore)

  // 创建设置值映射
  const settingValueMap = {
    uniqueOpened,
    showMenuButton,
    showFastEnter,
    showRefreshButton,
    showCrumbs,
    showWorkTab,
    showLanguage,
    showNprogress,
    colorWeak,
    watermarkVisible,
    menuOpenWidth,
    tabStyle,
    pageTransition,
    customRadius
  }

  // 获取设置值的方法
  const getSettingValue = (key: string) => {
    const settingRef = settingValueMap[key as keyof typeof settingValueMap]
    return settingRef?.value ?? null
  }

  // 统一的设置变更处理
  const handleSettingChange = (handlerName: string, value: any) => {
    const handler = (basicHandlers as any)[handlerName]
    if (typeof handler === 'function') {
      handler(value)
    } else {
      logger.warn(`Handler "${handlerName}" not found in basicHandlers`)
    }
  }
</script>
