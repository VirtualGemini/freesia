<!-- 系统logo -->
<template>
  <div class="flex-cc">
    <img
      :style="logoStyle"
      :src="logoUrl"
      @error="fallback"
      :alt="brandText('product', brand, language)"
      class="block object-contain"
    />
  </div>
</template>

<script setup lang="ts">
  import { brandImage, brandText, defaultLogo, type BrandValues } from '@/config/product'
  import { useSettingStore } from '@/store/modules/setting'
  const settings = useSettingStore()
  const logoUrl = computed(() => brandImage('logo', props.dark ?? settings.isDark, props.brand))
  function fallback(event: Event) {
    const img = event.target as HTMLImageElement
    const url = defaultLogo(props.dark ?? settings.isDark)
    if (img.getAttribute('src') !== url) img.src = url
  }
  defineOptions({ name: 'FreesiaLogo' })

  interface Props {
    brand?: BrandValues
    language?: string
    dark?: boolean
    /** logo 大小 */
    size?: number | string
  }

  const props = withDefaults(defineProps<Props>(), {
    dark: undefined,
    size: 36
  })

  const logoStyle = computed(() => {
    const size = Number.isFinite(Number(props.size)) ? `${props.size}px` : props.size
    return { width: size, height: size }
  })
</script>
