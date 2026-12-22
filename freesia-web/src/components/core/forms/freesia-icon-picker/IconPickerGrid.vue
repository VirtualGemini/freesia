<template>
  <ElScrollbar
    ref="scrollbar"
    class="freesia-icon-grid"
    @scroll="scrollTop = $event.scrollTop"
    @focusout="emit('preview')"
  >
    <div
      class="freesia-icon-grid__track"
      :style="{ height: `${rows * size}px` }"
      @mouseleave="leave"
    >
      <div
        v-if="hovered !== undefined"
        ref="highlightRef"
        class="freesia-icon-grid__highlight"
        aria-hidden="true"
        :style="{
          width: `${100 / columns}%`,
          height: `${size}px`,
          transform: `translate(${(hovered % columns) * 100}%, ${Math.floor(hovered / columns) * 100}%)`
        }"
      />
      <div
        class="freesia-icon-grid__window"
        :style="{
          gridTemplateColumns: `repeat(${columns}, 1fr)`,
          transform: `translateY(${firstRow * size}px)`
        }"
      >
        <button
          v-for="(entry, i) in visible"
          :key="entry.id"
          class="freesia-icon-tile"
          :class="{ 'is-highlighted': highlightedItems.has(start + i) }"
          type="button"
          :aria-label="entry.id"
          :aria-pressed="entry.id === selected"
          :data-index="start + i"
          :tabindex="i === 0 ? 0 : -1"
          @focus="emit('preview', entry)"
          @mouseenter="hover(start + i, entry, $event)"
          @click="emit('select', entry)"
          @keydown="move($event, start + i)"
        >
          <FreesiaSvgIcon :icon="entry.id" />
        </button>
      </div>
    </div>
  </ElScrollbar>
</template>

<script setup lang="ts">
  import type { ScrollbarInstance } from 'element-plus'
  import { useHighlightOverlap } from '@/hooks/core/useHighlightOverlap'
  import type { Entry } from './icons'
  const props = defineProps<{ entries: Entry[]; selected?: string; pageSize?: number }>()
  const emit = defineEmits<{ select: [entry: Entry]; preview: [entry?: Entry]; search: [] }>()
  const size = 44
  const scrollbar = ref<ScrollbarInstance>()
  const viewport = computed(() => scrollbar.value?.wrapRef)
  const { width, height } = useElementSize(viewport)
  const scrollTop = ref(0)
  const hovered = ref<number>()
  const { highlightRef, highlightedItems } = useHighlightOverlap(() => hovered.value)
  const columns = computed(() => Math.max(1, Math.floor(width.value / size)))
  const rows = computed(() => Math.ceil(props.entries.length / columns.value))
  // pageSize now controls the pre-render buffer, not the number of selectable icons.
  const buffer = computed(() =>
    Math.max(1, Math.min(4, Math.ceil((props.pageSize ?? 20) / columns.value)))
  )
  const firstRow = computed(() => Math.max(0, Math.floor(scrollTop.value / size) - buffer.value))
  const start = computed(() => firstRow.value * columns.value)
  const visible = computed(() => {
    const endRow = Math.ceil((scrollTop.value + height.value) / size) + buffer.value
    return props.entries.slice(start.value, endRow * columns.value)
  })
  watch([() => props.entries, columns], () => {
    leave()
    scrollTop.value = 0
    if (viewport.value) viewport.value.scrollTop = 0
  })

  function hover(index: number, entry: Entry, event: MouseEvent) {
    highlightedItems.set(index, event.currentTarget as HTMLButtonElement)
    hovered.value = index
    emit('preview', entry)
  }

  function leave() {
    hovered.value = undefined
    emit('preview')
  }

  async function focus(index: number) {
    const el = viewport.value
    if (!el || index >= props.entries.length) return
    if (index < 0) return emit('search')
    const y = Math.floor(index / columns.value) * size
    if (y < el.scrollTop) el.scrollTop = y
    else if (y + size > el.scrollTop + el.clientHeight) el.scrollTop = y + size - el.clientHeight
    scrollTop.value = el.scrollTop
    await nextTick()
    el.querySelector<HTMLElement>(`[data-index="${index}"]`)?.focus({ preventScroll: true })
  }

  function move(event: KeyboardEvent, index: number) {
    const offsets: Record<string, number> = {
      ArrowDown: columns.value,
      ArrowUp: -columns.value,
      ArrowRight: 1,
      ArrowLeft: -1
    }
    if (!event.isComposing && offsets[event.key]) {
      event.preventDefault()
      focus(index + offsets[event.key])
    }
  }
  defineExpose({ focus })
</script>
