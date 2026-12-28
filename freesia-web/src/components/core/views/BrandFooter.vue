<template>
  <footer
    v-if="owner || values.icp || values.police"
    class="flex flex-wrap justify-center gap-x-4 gap-y-1 p-3 text-xs text-g-600 break-all"
  >
    <component
      v-if="owner"
      :is="link ? 'a' : 'span'"
      :href="link || undefined"
      target="_blank"
      rel="noopener noreferrer"
    >
      © {{ years }} {{ owner }}
    </component>
    <a
      v-if="values.icp"
      href="https://beian.miit.gov.cn/"
      target="_blank"
      rel="noopener noreferrer"
      >{{ values.icp }}</a
    >
    <span v-if="values.police">{{ values.police }}</span>
  </footer>
</template>
<script setup lang="ts">
  import { brandLink, brandText, published, type BrandValues } from '@/config/product'
  const props = defineProps<{ draft?: BrandValues }>()
  const values = computed(() => props.draft ?? published.value)
  const link = computed(() => brandLink('copyrightUrl', values.value))
  const owner = computed(() => brandText('copyright', values.value))
  const current = String(new Date().getFullYear())
  const years = computed(() =>
    values.value.year && values.value.year !== current ? values.value.year + '–' + current : current
  )
</script>
