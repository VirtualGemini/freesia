<template>
  <ElTooltip
    v-bind="overflowTooltipOptions"
    :content="text"
    :visible="visible"
    @update:visible="setVisible"
  >
    <span ref="trigger" class="block min-w-0 truncate" v-bind="$attrs">{{ text }}</span>
  </ElTooltip>
</template>

<script lang="ts">
  import type { ElTooltipProps } from 'element-plus'

  // Ordinary table cells use Element Plus' lazy overflow detection with the same bubble.
  export const overflowTooltipOptions = {
    appendTo: 'body',
    effect: 'light',
    popperClass: 'freesia-overflow-tooltip',
    placement: 'top',
    showArrow: false,
    offset: 6,
    showAfter: 180,
    hideAfter: 350,
    enterable: true,
    transition: 'freesia-overflow-fade',
    popperOptions: { modifiers: [{ name: 'preventOverflow', options: { padding: 12 } }] }
  } satisfies Partial<ElTooltipProps>
</script>

<script setup lang="ts">
  import { ref, watch } from 'vue'

  defineOptions({ name: 'FreesiaOverflowTooltip', inheritAttrs: false })
  const props = defineProps<{ text: string }>()
  const trigger = ref<HTMLElement>()
  const visible = ref(false)

  function setVisible(open: boolean) {
    const el = trigger.value
    visible.value = !!(open && el && el.scrollWidth > el.clientWidth)
  }

  watch(
    () => props.text,
    () => setVisible(false)
  )
  watch(visible, (open, _, onCleanup) => {
    const el = trigger.value
    if (!open || !el) return
    const closeOnScroll = (event: Event) => {
      if (event.target instanceof Node && event.target.contains(el)) setVisible(false)
    }
    document.addEventListener('scroll', closeOnScroll, true)
    onCleanup(() => document.removeEventListener('scroll', closeOnScroll, true))
  })
</script>

<style lang="scss">
  .el-popper.is-light.freesia-overflow-tooltip {
    max-width: min(420px, 100vw - 24px);
    max-height: min(320px, 50vh);
    padding: 8px 12px;
    overflow: auto;
    font-size: 13px;
    line-height: 1.5;
    color: var(--freesia-gray-800);
    overflow-wrap: anywhere;
    white-space: pre-wrap;
    user-select: text;
    background: var(--default-box-color);
    border: 1px solid var(--freesia-card-border);
    border-radius: var(--el-border-radius-small);
    box-shadow: var(--el-box-shadow-light);
  }

  @media (prefers-reduced-motion: no-preference) {
    .freesia-overflow-fade-enter-active,
    .freesia-overflow-fade-leave-active {
      transition: opacity 90ms ease;
    }

    .freesia-overflow-fade-enter-from,
    .freesia-overflow-fade-leave-to {
      opacity: 0;
    }
  }
</style>
