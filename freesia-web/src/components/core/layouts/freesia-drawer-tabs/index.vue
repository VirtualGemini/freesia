<template>
  <div
    ref="tabsShellRef"
    @scroll.capture="onScroll"
    class="tab-scroll-shell"
    :class="{ 'is-scrollable': tabsScrollable }"
    @click.capture="tabsDrag.preventClickAfterDrag"
    @pointercancel="tabsDrag.endDrag"
    @pointerdown="startTabsDrag"
    @pointermove="tabsDrag.moveDrag"
    @pointerup="tabsDrag.endDrag"
  >
    <ElButton
      v-if="tabsScrollable"
      :icon="ArrowLeft"
      :disabled="!canScrollTabsLeft"
      link
      size="small"
      class="tab-scroll-nav tab-scroll-nav--left"
      :aria-label="t('common.scrollTabsLeft')"
      @click="scrollTabs('left')"
    />
    <ElTabs
      v-model="activeTab"
      class="tab-scroll-tabs"
      :class="{
        'edit-tabs': variant === 'edit',
        'detail-tabs': variant === 'detail',
        'is-dragging': tabsDrag.isDragging.value,
        'tabs-no-anim': !tabTransitionReady
      }"
    >
      <slot />
    </ElTabs>
    <ElButton
      v-if="tabsScrollable"
      :icon="ArrowRight"
      :disabled="!canScrollTabsRight"
      link
      size="small"
      class="tab-scroll-nav tab-scroll-nav--right"
      :aria-label="t('common.scrollTabsRight')"
      @click="scrollTabs('right')"
    />
  </div>
</template>

<script setup lang="ts">
  import { ref, watch, onMounted, onBeforeUnmount } from 'vue'
  import { useI18n } from 'vue-i18n'
  import { ArrowLeft, ArrowRight } from '@element-plus/icons-vue'
  import { useHorizontalDragScroll } from '@/hooks/core/useHorizontalDragScroll'

  const props = defineProps<{ variant: 'edit' | 'detail'; tabTransitionReady: boolean }>()
  const activeTab = defineModel<string>({ required: true })
  const { t, locale } = useI18n()
  const tabsShellRef = ref<HTMLElement>()
  const tabsScrollable = ref(false)
  const canScrollTabsLeft = ref(false)
  const canScrollTabsRight = ref(false)
  const tabsDrag = useHorizontalDragScroll()

  const getTabsScroller = (shell?: HTMLElement) =>
    shell?.querySelector<HTMLElement>('.el-tabs__nav-scroll')

  const updateTabsScrollState = () => {
    const scroller = getTabsScroller(tabsShellRef.value)
    if (!scroller) {
      tabsScrollable.value = false
      canScrollTabsLeft.value = false
      canScrollTabsRight.value = false
      return
    }
    const maxScrollLeft = scroller.scrollWidth - scroller.clientWidth
    // Compare against the full strip, not the space left after showing both arrows.
    tabsScrollable.value = scroller.scrollWidth > (tabsShellRef.value?.clientWidth ?? 0) + 1
    canScrollTabsLeft.value = scroller.scrollLeft > 1
    canScrollTabsRight.value = scroller.scrollLeft < maxScrollLeft - 1
  }

  function onScroll(event: Event) {
    if (event.target === getTabsScroller(tabsShellRef.value)) updateTabsScrollState()
  }

  const scrollTabs = (direction: 'left' | 'right') => {
    const scroller = getTabsScroller(tabsShellRef.value)
    if (!scroller) return
    const distance = Math.max(scroller.clientWidth * 0.8, 96)
    scroller.scrollBy({
      left: direction === 'left' ? -distance : distance,
      behavior: 'smooth'
    })
  }

  // 仅当指针落在标签条（nav-scroll）上才发起拖拽，避免影响 Tab 内表单控件的交互。
  const startTabsDrag = (event: PointerEvent) => {
    const target = event.target as HTMLElement | null
    if (!target || !target.closest('.el-tabs__nav-scroll')) return
    tabsDrag.startDrag(event, getTabsScroller(tabsShellRef.value), updateTabsScrollState)
  }

  let observer: ResizeObserver | undefined
  onMounted(() => {
    updateTabsScrollState()
    const scroller = getTabsScroller(tabsShellRef.value)
    if (!scroller || typeof ResizeObserver === 'undefined') return
    observer = new ResizeObserver(updateTabsScrollState)
    observer.observe(scroller)
    const nav = scroller.querySelector('.el-tabs__nav')
    if (nav) observer.observe(nav)
  })
  onBeforeUnmount(() => observer?.disconnect())
  watch([activeTab, locale, () => props.tabTransitionReady], updateTabsScrollState, {
    flush: 'post'
  })
</script>

<style scoped>
  .tab-scroll-tabs {
    margin-top: 14px;
  }

  .tab-scroll-shell {
    position: relative;
  }

  .tab-scroll-shell.is-scrollable .tab-scroll-tabs :deep(.el-tabs__header) {
    padding-right: 28px;
    padding-left: 28px;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-wrap.is-scrollable) {
    padding: 0;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-prev),
  .tab-scroll-tabs :deep(.el-tabs__nav-next) {
    display: none;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-scroll) {
    overflow-x: auto;
    scrollbar-width: none;
    touch-action: pan-y;
    cursor: grab;
    user-select: none;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav-scroll::-webkit-scrollbar) {
    display: none;
  }

  .tab-scroll-tabs :deep(.el-tabs__nav) {
    flex-wrap: nowrap;
    transform: none !important;
  }

  .tab-scroll-tabs.is-dragging :deep(.el-tabs__nav-scroll) {
    cursor: grabbing;
  }

  .tab-scroll-nav {
    position: absolute;
    top: 0;
    z-index: 2;
    width: 24px;
    height: 32px;
    padding: 0;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
  }

  .tab-scroll-nav--left {
    left: 0;
  }

  .tab-scroll-nav--right {
    right: 0;
  }

  .tab-scroll-nav.is-disabled {
    opacity: 0.35;
  }

  .tab-scroll-tabs :deep(.el-tabs__header) {
    margin-bottom: 2px;
  }

  .tabs-no-anim :deep(.el-tabs__item) {
    transition: none !important;
  }
</style>
