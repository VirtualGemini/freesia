<template>
  <div>
    <SectionTitle :title="$t('setting.color.title')" class="mt-10" />
    <div v-spring.border class="color-options flex justify-between mb-2.5">
      <button
        v-for="color in configOptions.mainColors"
        :key="color"
        type="button"
        :aria-label="color"
        :aria-pressed="color === systemThemeColor"
        :class="{ 'is-active': color === systemThemeColor }"
        class="flex-cc size-[23px] cursor-pointer rounded-full transition-opacity hover:opacity-85"
        :style="{ background: color }"
        @click="colorHandlers.selectColor(color)"
      >
        <FreesiaSvgIcon
          v-if="color === systemThemeColor"
          icon="ri:check-fill"
          class="text-base text-[var(--freesia-on-primary)]"
        />
      </button>
    </div>
    <div class="flex-cb text-sm text-g-700 pt-1">
      <span>{{ $t('setting.color.custom') }}</span>
      <div class="flex-c gap-2">
        <span class="font-mono text-xs">{{ systemThemeColor }}</span>
        <ElColorPicker
          size="small"
          color-format="hex"
          :aria-label="$t('setting.color.custom')"
          :model-value="systemThemeColor"
          @change="(color) => colorHandlers.selectColor(color || configOptions.mainColors[0])"
        />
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
  const { systemThemeColor } = storeToRefs(settingStore)
  const { configOptions } = useSettingsConfig()
  const { colorHandlers } = useSettingsHandlers()
</script>

<style scoped>
  .color-options::before {
    --spring-radius: 50%;

    border: none;
    outline: 2px solid var(--theme-color);
    outline-offset: 2px;
  }
</style>
