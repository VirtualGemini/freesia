<template>
  <div class="freesia-card p-5 flex-b mb-5 max-sm:mb-4">
    <div>
      <h2 class="text-2xl font-medium">{{ product.adminName }}</h2>
      <p class="text-g-700 mt-1 break-words">{{
        brandText('introduction') || product.description
      }}</p>
      <div v-if="linkList.length" class="flex flex-wrap gap-3.5 max-w-150 mt-9">
        <a
          v-for="link in linkList"
          :key="link.key"
          :href="link.url"
          target="_blank"
          rel="noopener noreferrer"
          class="w-60 flex-cb h-12.5 px-3.5 border border-g-300 c-p rounded-lg text-sm bg-g-100 duration-300 hover:-translate-y-1 max-sm:w-full"
        >
          <span class="text-g-700">{{ $t('brand.' + link.key) }}</span>
          <FreesiaSvgIcon icon="ri:arrow-right-s-line" class="text-lg text-g-600" />
        </a>
      </div>
    </div>
    <img class="w-75 max-md:!hidden" src="@imgs/draw/draw1.png" alt="" />
  </div>
</template>

<script setup lang="ts">
  import { brandLink, brandText, product } from '@/config/product'
  const linkList = computed(() =>
    ['website', 'repository', 'docs']
      .map((key) => ({ key, url: brandLink(key) }))
      .filter((link) => link.url)
  )
</script>
