<script setup lang="ts">
  import { useAvatarImage } from '@/hooks/core/useAvatarImage'
  const props = defineProps<{ path?: string | null; label: string }>()
  const image = useAvatarImage(() => props.path)
  const initial = computed(() => Array.from(props.label.trim())[0] || '?')
</script>

<template>
  <div class="flex-cc shrink-0 overflow-hidden bg-g-200 text-g-800" role="img" :aria-label="label">
    <ElImage
      v-if="image"
      :src="image"
      fit="cover"
      class="size-full"
      :preview-src-list="[image]"
      preview-teleported
    >
      <template #error>
        <span class="flex-cc size-full">{{ initial }}</span>
      </template>
    </ElImage>
    <span v-else>{{ initial }}</span>
  </div>
</template>
