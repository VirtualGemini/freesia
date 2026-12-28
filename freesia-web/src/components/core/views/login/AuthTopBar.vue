<!-- 授权页右上角组件 -->
<template>
  <div
    class="absolute w-full flex-cb top-4.5 z-10 flex-c !justify-end max-[1180px]:!justify-between"
  >
    <div class="flex-cc min-w-0 !hidden max-[1180px]:!flex ml-2 max-sm:ml-6">
      <FreesiaLogo :brand="brand" :dark="dark" class="icon" size="46" />
      <h1 class="text-xl truncate ml-2" data-language-static>{{ brandText('system', brand) }}</h1>
    </div>

    <div class="flex-cc gap-1.5 mr-2 max-sm:mr-5">
      <div
        :inert="!!brand || undefined"
        class="color-picker-expandable relative flex-c max-sm:!hidden"
      >
        <div
          class="color-dots absolute right-0 rounded-full flex-c gap-2 rounded-5 px-2.5 py-2 pr-9 pl-2.5 opacity-0"
        >
          <button
            v-for="(color, index) in mainColors"
            type="button"
            :aria-label="color"
            :aria-pressed="!brandAccent && color === presetKey(systemThemeColor)"
            :key="color"
            class="color-dot relative size-5 c-p flex-cc rounded-full opacity-0"
            :style="{ background: themeSwatch(color), '--index': index }"
            @click="changeThemeColor(color)"
          >
            <FreesiaSvgIcon
              v-if="!brandAccent && color === presetKey(systemThemeColor)"
              icon="ri:check-fill"
              class="text-white drop-shadow-sm"
            />
          </button>
        </div>
        <div class="btn palette-btn relative z-[2] h-8 w-8 c-p flex-cc tad-300">
          <FreesiaSvgIcon
            icon="ri:palette-line"
            class="text-xl text-g-800 transition-colors duration-300"
          />
        </div>
      </div>
      <FreesiaLanguageMenu
        v-if="shouldShowLanguage"
        :inert="!!brand || undefined"
        @select="changeLanguage"
      >
        <div class="btn language-btn h-8 w-8 c-p flex-cc tad-300">
          <FreesiaSvgIcon
            icon="ri:translate-2"
            class="text-[19px] text-g-800 transition-colors duration-300"
          />
        </div>
      </FreesiaLanguageMenu>
      <button
        v-if="toggleTheme || shouldShowThemeToggle"
        type="button"
        :aria-label="$t((props.dark ?? isDark) ? 'brand.light' : 'brand.dark')"
        class="btn theme-btn h-8 w-8 c-p flex-cc tad-300"
        @click="(toggleTheme ?? themeAnimation)()"
      >
        <FreesiaSvgIcon
          :icon="(props.dark ?? isDark) ? 'ri:sun-fill' : 'ri:moon-line'"
          class="text-xl text-g-800 transition-colors duration-300"
        />
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { presetKey, themeSwatch } from '@/config/modules/themeColors'
  import FreesiaLanguageMenu from '@/components/core/layouts/freesia-language-menu/index.vue'
  import { useI18n } from 'vue-i18n'
  import { useSettingStore } from '@/store/modules/setting'
  import { useUserStore } from '@/store/modules/user'
  import { applyThemeColor } from '@/hooks/core/useTheme'
  import { useHeaderBar } from '@/hooks/core/useHeaderBar'
  import { changeLanguageWithMotion } from '@/utils/ui/language-motion'
  import { themeAnimation } from '@/utils/ui/animation'
  import { LanguageEnum } from '@/enums/appEnum'
  import AppConfig from '@/config'
  import { brandText, type BrandValues } from '@/config/product'

  defineOptions({ name: 'AuthTopBar' })

  const props = withDefaults(
    defineProps<{ brand?: BrandValues; dark?: boolean; toggleTheme?: () => void }>(),
    {
      dark: undefined
    }
  )
  const settingStore = useSettingStore()
  const userStore = useUserStore()
  const { isDark, brandAccent, systemThemeColor } = storeToRefs(settingStore)
  const { shouldShowThemeToggle, shouldShowLanguage } = useHeaderBar()
  const { locale } = useI18n()

  const mainColors = AppConfig.systemMainColor

  const changeLanguage = (lang: LanguageEnum) => {
    if (locale.value === lang) return
    void changeLanguageWithMotion(() => {
      locale.value = lang
      userStore.setLanguage(lang)
    }, settingStore.languageTransition)
  }

  const changeThemeColor = (color: string) => {
    if (!brandAccent.value && presetKey(systemThemeColor.value) === color) return
    applyThemeColor(color, 'selection')
  }
</script>

<style scoped>
  .color-dots {
    pointer-events: none;
    backdrop-filter: blur(10px);
    box-shadow: 0 2px 12px var(--freesia-gray-300);
    transition:
      opacity 0.3s ease,
      transform 0.3s ease;
    transform: translateX(10px);
  }

  .color-dot {
    box-shadow: 0 2px 4px rgb(0 0 0 / 15%);
    transition: all 0.3s cubic-bezier(0.4, 0, 0.2, 1);
    transition-delay: calc(var(--index) * 0.05s);
    transform: translateX(20px) scale(0.8);
  }

  .color-dot:hover {
    box-shadow: 0 4px 8px rgb(0 0 0 / 20%);
    transform: translateX(0) scale(1.1);
  }

  .color-picker-expandable:is(:hover, :has(:focus-visible)) .color-dots {
    pointer-events: auto;
    opacity: 1;
    transform: translateX(0);
  }

  .color-picker-expandable:is(:hover, :has(:focus-visible)) .color-dot {
    opacity: 1;
    transform: translateX(0) scale(1);
  }

  .dark .color-dots {
    background-color: var(--freesia-gray-200);
    box-shadow: none;
  }

  .color-picker-expandable:hover .palette-btn :deep(.freesia-svg-icon) {
    color: var(--theme-color);
  }
</style>
