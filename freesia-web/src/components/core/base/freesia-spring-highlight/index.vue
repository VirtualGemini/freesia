<template>
  <div
    ref="root"
    class="freesia-spring-highlight"
    :style="{
      '--freesia-slide-duration': duration == null ? undefined : `${Math.max(0, duration)}ms`,
      '--freesia-slide-easing': easing,
      '--freesia-highlight-color': color,
      '--freesia-highlight-fade': `${Math.max(0, colorDuration)}ms`
    }"
    @pointerleave="clear"
  >
    <div
      v-if="active"
      ref="highlightRef"
      class="freesia-spring-highlight__background"
      aria-hidden="true"
      :style="{ ...active.style, background, borderRadius: radius }"
    />
    <slot :bind-item="bindItem" :clear="clear" />
  </div>
</template>

<script setup lang="ts">
  import { ref, shallowRef, watch, type CSSProperties } from 'vue'
  import { useResizeObserver } from '@vueuse/core'
  import { useHighlightOverlap } from '@/hooks/core/useHighlightOverlap'

  defineOptions({ name: 'FreesiaSpringHighlight' })

  type Key = string | number
  interface Props {
    disabled?: boolean
    /** 背景滑动时长（毫秒）与 CSS 缓动曲线，默认沿用 highlightSlide。 */
    duration?: number
    easing?: string
    /** 文字和图标的变色时长（毫秒）。 */
    colorDuration?: number
    /** 原项被背景覆盖的面积占比降至此值时恢复原色，取值 0–1。 */
    releaseThreshold?: number
    color?: string
    background?: string
    radius?: string
  }
  const props = withDefaults(defineProps<Props>(), {
    colorDuration: 100,
    color: 'var(--el-color-primary)',
    background: 'var(--el-color-primary-light-9)',
    radius: '8px'
  })

  const root = ref<HTMLElement>()
  const active = shallowRef<{ key: Key; style: CSSProperties }>()
  const { highlightRef, highlightedItems } = useHighlightOverlap(
    () => active.value?.key,
    () => props.releaseThreshold
  )

  function bindItem(key: Key) {
    return {
      class: {
        'freesia-spring-highlight__item': true,
        'is-highlighted': highlightedItems.has(key)
      },
      onPointerenter: (event: PointerEvent) => enter(key, event),
      onVnodeUnmounted: () => {
        if (active.value?.key === key) clear()
      }
    }
  }

  function enter(key: Key, event: PointerEvent) {
    const container = root.value
    const item = event.currentTarget
    if (
      !container ||
      props.disabled ||
      event.pointerType === 'touch' ||
      !(item instanceof HTMLElement)
    )
      return
    // 视口坐标包含虚拟列表窗口的 translate，换算到可滚动容器的内边缘。
    const box = item.getBoundingClientRect()
    const origin = container.getBoundingClientRect()
    const x = box.left - origin.left + container.scrollLeft - container.clientLeft
    const y = box.top - origin.top + container.scrollTop - container.clientTop
    highlightedItems.set(key, item)
    active.value = {
      key,
      style: {
        width: `${box.width}px`,
        height: `${box.height}px`,
        transform: `translate(${x}px, ${y}px)`
      }
    }
  }

  function clear() {
    active.value = undefined
  }

  watch(() => props.disabled, clear)
  useResizeObserver(root, clear)
  defineExpose({ clear })
</script>

<style scoped lang="scss">
  .freesia-spring-highlight {
    position: relative;
    isolation: isolate;

    &__background {
      position: absolute;
      top: 0;
      left: 0;
      z-index: -1;
      pointer-events: none;

      @include highlightSlide();
    }

    :deep(.freesia-spring-highlight__item) {
      @media (prefers-reduced-motion: no-preference) {
        transition: color var(--freesia-highlight-fade) ease-out;
      }

      &.is-highlighted {
        color: var(--freesia-highlight-color);
      }
    }
  }
</style>
