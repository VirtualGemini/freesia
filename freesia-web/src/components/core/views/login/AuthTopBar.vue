<!-- 授权页右上角组件 -->
<template>
  <div
    class="absolute w-full flex-cb top-4.5 z-10 flex-c !justify-end max-[1180px]:!justify-between"
  >
    <div class="flex-cc min-w-0 !hidden max-[1180px]:!flex ml-2 max-sm:ml-6">
      <FreesiaLogo
        :brand="preview?.values"
        :language="preview?.language"
        :dark="preview?.dark"
        class="icon shrink-0"
        size="46"
      />
      <h1 class="text-xl truncate ml-2" data-language-static>{{
        loginTitle(preview?.values, preview?.language)
      }}</h1>
    </div>

    <div class="flex-cc gap-1.5 mr-2 max-sm:mr-5">
      <div class="color-picker-expandable relative flex-c" :class="{ 'max-sm:!hidden': !preview }">
        <div
          :class="{ 'without-language': !shouldShowLanguage }"
          class="color-dots absolute right-0 rounded-full flex-c gap-2 rounded-5 px-2.5 py-2 pr-9 pl-2.5 opacity-0"
        >
          <button
            v-for="(color, index) in mainColors"
            type="button"
            :aria-label="color || t('brand.identity', {}, { locale: preview?.language ?? locale })"
            :aria-pressed="color === selectedColor"
            :key="color"
            class="color-dot relative size-5 c-p flex-cc rounded-full opacity-0"
            :style="{ background: color ? themeSwatch(color) : custom, '--index': index }"
            @click="changeThemeColor(color)"
          >
            <FreesiaSvgIcon
              v-if="color === selectedColor"
              icon="ri:check-fill"
              class="text-white drop-shadow-sm"
            />
          </button>
        </div>
        <button
          type="button"
          class="btn palette-btn relative z-[2] h-8 w-8 c-p flex-cc tad-300"
          :aria-label="t('setting.color.title', {}, { locale: preview?.language ?? locale })"
        >
          <FreesiaSvgIcon
            icon="ri:palette-line"
            class="text-xl text-g-800 transition-colors duration-300"
          />
        </button>
      </div>
      <FreesiaLanguageMenu
        v-if="shouldShowLanguage"
        :language="preview?.language"
        :teleported="!preview"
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
        v-if="preview || shouldShowThemeToggle"
        type="button"
        :aria-label="
          t(
            (preview?.dark ?? isDark) ? 'brand.light' : 'brand.dark',
            {},
            { locale: preview?.language ?? locale }
          )
        "
        class="btn theme-btn h-8 w-8 c-p flex-cc tad-300"
        @click="(preview?.toggleTheme ?? themeAnimation)()"
      >
        <FreesiaSvgIcon
          :icon="(preview?.dark ?? isDark) ? 'ri:sun-fill' : 'ri:moon-line'"
          class="text-xl text-g-800 transition-colors duration-300"
        />
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
  import { freesiaViolet, themePresets, presetKey, themeSwatch } from '@/config/modules/themeColors'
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
  import type { LoginPreview } from './preview'
  import { loginTitle } from '@/config/product'

  defineOptions({ name: 'AuthTopBar' })

  const props = defineProps<{ preview?: LoginPreview }>()
  const settingStore = useSettingStore()
  const userStore = useUserStore()
  const { isDark, brandAccent, systemThemeColor } = storeToRefs(settingStore)
  const { shouldShowThemeToggle, shouldShowLanguage } = useHeaderBar()
  const { locale, t } = useI18n()

  const custom = computed(() => {
    const values = props.preview?.values
    if (!values || !(values.lightColor || values.darkColor)) return
    const { light, dark } = themePresets[freesiaViolet]
    return `linear-gradient(to top right, ${values.lightColor || light} 50%, ${values.darkColor || dark} 50%)`
  })
  const mainColors = computed(() =>
    custom.value ? ['', ...AppConfig.systemMainColor] : AppConfig.systemMainColor
  )
  const selectedColor = computed(() => {
    if (props.preview) return props.preview.color || (custom.value ? '' : freesiaViolet)
    return brandAccent.value ? undefined : presetKey(systemThemeColor.value)
  })

  const changeLanguage = (lang: LanguageEnum) => {
    if (props.preview) return props.preview.changeLanguage(lang)
    if (locale.value === lang) return
    void changeLanguageWithMotion(() => {
      locale.value = lang
      userStore.setLanguage(lang)
    }, settingStore.languageTransition)
  }

  const changeThemeColor = (color: string) => {
    if (props.preview) return props.preview.changeColor(color)
    if (selectedColor.value === color) return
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

  @media (width < 640px) {
    .color-dots {
      top: 100%;
      right: -76px;
      padding-right: 10px;
      background: var(--default-box-color);

      &.without-language {
        right: -38px;
      }
    }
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

  .color-picker-expandable:is(:hover, :has(:focus-visible, .palette-btn:focus)) .color-dots {
    pointer-events: auto;
    opacity: 1;
    transform: translateX(0);
  }

  .color-picker-expandable:is(:hover, :has(:focus-visible, .palette-btn:focus)) .color-dot {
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
