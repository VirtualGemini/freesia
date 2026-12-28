<template>
  <img
    v-if="art && art !== failed"
    :src="art"
    alt=""
    class="size-full object-contain"
    @error="failed = art"
  />
  <ThemeSvg v-else :src="loginIcon" size="100%" />
</template>

<script setup lang="ts">
  import loginIcon from '@imgs/svg/login_icon.svg'
  import { brandImage, type BrandValues } from '@/config/product'

  const props = defineProps<{ brand?: BrandValues; dark: boolean }>()
  const art = computed(() => brandImage('illustration', props.dark, props.brand))
  const failed = ref('')
</script>
