<template>
  <div>
    <SectionTitle :title="$t('setting.box.title')" class="mt-10" />
    <div v-spring.active class="box-options box-border flex-cb p-1 mt-5 rounded-lg bg-g-200">
      <div
        v-for="option in boxStyleOptions"
        :key="option.value"
        class="w-[calc(50%-3px)] h-8.5 leading-8.5 text-sm text-center c-p select-none rounded-md transition-colors duration-100"
        :class="
          isActive(option.type) ? 'is-active text-g-800 dark:!text-white' : 'hover:text-g-800'
        "
        @click="boxStyleHandlers.setBoxMode(option.type)"
      >
        {{ option.label }}
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { vSpring } from '@/components/core/base/freesia-spring-highlight/directive'
  import SectionTitle from './SectionTitle.vue'
  import { useSettingStore } from '@/store/modules/setting'
  import { useSettingsConfig } from '../composables/useSettingsConfig'
  import { useSettingsHandlers } from '../composables/useSettingsHandlers'
  import { storeToRefs } from 'pinia'

  const settingStore = useSettingStore()
  const { boxBorderMode } = storeToRefs(settingStore)
  const { boxStyleOptions } = useSettingsConfig()
  const { boxStyleHandlers } = useSettingsHandlers()

  // 判断当前选项是否激活
  const isActive = (type: 'border-mode' | 'shadow-mode') => {
    return type === 'border-mode' ? boxBorderMode.value : !boxBorderMode.value
  }
</script>

<style scoped>
  .box-options {
    --spring-background: var(--default-box-color);
  }

  .dark .box-options {
    --spring-background: var(--freesia-gray-300);
  }
</style>
