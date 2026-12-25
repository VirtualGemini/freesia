<template>
  <span class="mail-layer-name" :title="label">
    <span ref="clip" class="mail-layer-name__clip">
      <span
        ref="track"
        :key="label"
        class="mail-layer-name__track"
        :class="{ 'is-scrolling': motion }"
        :style="motion"
        >{{ label }}</span
      >
    </span>
  </span>
</template>

<script setup lang="ts">
  import { ref } from 'vue'
  import { useResizeObserver } from '@vueuse/core'

  defineProps<{ label: string }>()
  const clip = ref<HTMLElement>()
  const track = ref<HTMLElement>()
  const motion = ref<Record<string, string>>()

  useResizeObserver([clip, track], () => {
    if (!clip.value || !track.value) return
    const width = clip.value.clientWidth
    const overflow = track.value.scrollWidth - width
    motion.value =
      width && overflow > 0
        ? { '--travel': `-${overflow}px`, '--duration': `${Math.max(2, overflow / 42)}s` }
        : undefined
  })
</script>

<style scoped lang="scss">
  .mail-layer-name {
    display: block;
    min-width: 0;
  }

  .mail-layer-name__clip {
    display: block;
    overflow: hidden;
    white-space: nowrap;
  }

  .mail-layer-name__track {
    display: block;
    width: max-content;

    @media (prefers-reduced-motion: no-preference) {
      &.is-scrolling {
        animation: read-name var(--duration) linear infinite alternate;
      }
    }
  }

  @keyframes read-name {
    0%,
    12% {
      transform: translateX(0);
    }

    88%,
    100% {
      transform: translateX(var(--travel));
    }
  }
</style>
