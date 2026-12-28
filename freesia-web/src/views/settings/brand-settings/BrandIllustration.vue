<template>
  <div ref="sample" class="size-full" :class="{ dark }">
    <LoginIllustration :brand="draft" :dark="dark" />
  </div>
</template>

<script setup lang="ts">
  import LoginIllustration from '@/components/core/views/login/LoginIllustration.vue'
  import { freesiaViolet } from '@/config/modules/themeColors'
  import type { BrandValues } from '@/config/product'
  import { setElementThemeColor } from '@/utils/ui/colors'

  const props = defineProps<{ draft: BrandValues; dark: boolean }>()
  const sample = ref<HTMLElement>()
  watchEffect(() => {
    if (!sample.value) return
    setElementThemeColor(
      freesiaViolet,
      props.dark,
      props.draft[props.dark ? 'darkColor' : 'lightColor'] || undefined,
      sample.value.style
    )
  })
</script>

<style scoped>
  /* The day sample must stay light even when the editor is dark. */
  div:not(.dark) {
    --default-box-color: #fff;
  }
</style>
