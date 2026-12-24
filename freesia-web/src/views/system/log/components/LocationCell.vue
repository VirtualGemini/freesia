<template>
  <div class="location-cell" :data-alternate="alternate">{{ logLocation(row, locale) }}</div>
</template>

<script setup lang="ts">
  import { useI18n } from 'vue-i18n'
  import type { LogRecord } from '@/api/log'
  import { logLocation } from '../utils'

  const { row } = defineProps<{ row: LogRecord }>()
  const { locale } = useI18n()
  const alternate = computed(() => logLocation(row, locale.value === 'en' ? 'zh' : 'en'))
</script>

<style scoped>
  .location-cell {
    line-height: 1.35;
    white-space: nowrap;
  }

  /* Reserve the wider translation when the table measures natural column widths. */
  .location-cell::after {
    display: block;
    height: 0;
    visibility: hidden;
    content: attr(data-alternate);
  }
</style>
