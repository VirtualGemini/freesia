<!-- 系统logo -->
<template>
  <div class="flex-cc">
    <img
      :style="logoStyle"
      :src="logoUrl"
      @error="fallback"
      :alt="product.name"
      class="block object-contain"
    />
  </div>
</template>

<script setup lang="ts">
  import { brandImage, product, defaultLogo } from '@/config/product'
  import { useSettingStore } from '@/store/modules/setting'
  const settings = useSettingStore()
  const logoUrl = computed(() => brandImage('logo', settings.isDark))
  function fallback(event: Event) {
    const img = event.target as HTMLImageElement
    if (img.getAttribute('src') !== defaultLogo) img.src = defaultLogo
  }
  defineOptions({ name: 'FreesiaLogo' })

  interface Props {
    /** logo 大小 */
    size?: number | string
  }

  const props = withDefaults(defineProps<Props>(), {
    size: 36
  })

  const logoStyle = computed(() => ({ width: `${props.size}px`, height: `${props.size}px` }))
</script>
