<template>
  <div class="location-cell">
    <span>{{ locationText }}</span>
  </div>
</template>

<script setup lang="ts">
  import { formatLocation } from '../utils'

  const props = defineProps<{
    countryName?: string
    provinceName?: string
    cityName?: string
  }>()

  const locationText = computed(() =>
    formatLocation(props.countryName, props.provinceName, props.cityName)
  )
</script>

<style scoped>
  .location-cell {
    display: grid;
    gap: 2px;
    min-width: 0;
    line-height: 1.35;
  }
</style>
