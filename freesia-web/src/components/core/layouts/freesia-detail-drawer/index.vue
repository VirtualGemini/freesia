<template>
  <ElDrawer
    v-model="visible"
    :title="title"
    :size="drawerSize"
    destroy-on-close
    append-to-body
    @closed="$emit('closed')"
    @opened="tabTransitionReady = true"
  >
    <ElScrollbar>
      <div class="freesia-detail-page">
        <section class="detail-hero">
          <div class="hero-identity" :class="{ 'hero-identity--no-media': !heroIcon }">
            <div v-if="heroIcon" class="hero-media">
              <div class="hero-icon">
                <FreesiaSvgIcon :icon="heroIcon" />
              </div>
            </div>
            <div class="hero-copy">
              <div class="hero-title-row">
                <span v-if="heroTitlePrefix" class="hero-title">{{ heroTitlePrefix }}</span>
                <h1 class="hero-title">{{ heroTitle }}</h1>
                <slot name="status" />
              </div>
              <p v-if="heroSubtitle" class="hero-subtitle">{{ heroSubtitle }}</p>
            </div>
          </div>
        </section>

        <div
          ref="detailTabsShellRef"
          class="tab-scroll-shell"
          :class="{ 'is-scrollable': detailTabsScrollable }"
          @click.capture="detailTabsDrag.preventClickAfterDrag"
          @pointercancel="detailTabsDrag.endDrag"
          @pointerdown="startDetailTabsDrag"
          @pointermove="detailTabsDrag.moveDrag"
          @pointerup="detailTabsDrag.endDrag"
        >
          <ElButton
            v-if="detailTabsScrollable"
            :icon="ArrowLeft"
            :disabled="!canScrollDetailTabsLeft"
            link
            size="small"
            class="tab-scroll-nav tab-scroll-nav--left"
            :aria-label="t('common.scrollTabsLeft')"
            @click="scrollDetailTabs('left')"
          />
          <ElTabs
            v-model="activeTab"
            class="detail-tabs tab-scroll-tabs"
            :class="{
              'is-dragging': detailTabsDrag.isDragging.value,
              'tabs-no-anim': !tabTransitionReady
            }"
          >
            <slot />
          </ElTabs>
          <ElButton
            v-if="detailTabsScrollable"
            :icon="ArrowRight"
            :disabled="!canScrollDetailTabsRight"
            link
            size="small"
            class="tab-scroll-nav tab-scroll-nav--right"
            :aria-label="t('common.scrollTabsRight')"
            @click="scrollDetailTabs('right')"
          />
        </div>
      </div>
    </ElScrollbar>
  </ElDrawer>
</template>

<script setup lang="ts">
  import { useWindowSize } from '@vueuse/core'
  import { ArrowLeft, ArrowRight } from '@element-plus/icons-vue'
  import { useHorizontalDragScroll } from '@/hooks/core/useHorizontalDragScroll'
  import { useI18n } from 'vue-i18n'

  const visible = defineModel<boolean>('visible', { required: true })
  const props = defineProps<{
    title: string
    heroTitle: string
    heroTitlePrefix?: string
    heroSubtitle?: string
    heroIcon?: string
    firstTab: string
  }>()
  defineEmits<{ closed: [] }>()
  const { t } = useI18n()
  const { width } = useWindowSize()
  const activeTab = ref(props.firstTab)
  const tabTransitionReady = ref(false)
  const detailTabsShellRef = ref<HTMLElement>()
  const detailTabsScrollable = ref(false)
  const canScrollDetailTabsLeft = ref(false)
  const canScrollDetailTabsRight = ref(false)
  const detailTabsDrag = useHorizontalDragScroll()

  const drawerSize = computed(() => {
    if (width.value <= 640) return '100%'
    if (width.value <= 960) return '86%'
    return '760px'
  })

  watch([visible, () => props.firstTab], ([open]) => {
    if (open) activeTab.value = props.firstTab
    else tabTransitionReady.value = false
  })

  watch([detailTabsShellRef, activeTab, width, tabTransitionReady], updateDetailTabsScrollState, {
    flush: 'post'
  })

  function getTabsScroller(shell?: HTMLElement) {
    return shell?.querySelector<HTMLElement>('.el-tabs__nav-scroll')
  }

  function updateDetailTabsScrollState() {
    const tabsScroller = getTabsScroller(detailTabsShellRef.value)
    if (!tabsScroller) {
      detailTabsScrollable.value = false
      canScrollDetailTabsLeft.value = false
      canScrollDetailTabsRight.value = false
      return
    }

    const maxScrollLeft = tabsScroller.scrollWidth - tabsScroller.clientWidth
    detailTabsScrollable.value = maxScrollLeft > 1
    canScrollDetailTabsLeft.value = tabsScroller.scrollLeft > 1
    canScrollDetailTabsRight.value = tabsScroller.scrollLeft < maxScrollLeft - 1
  }

  function scrollDetailTabs(direction: 'left' | 'right') {
    const tabsScroller = getTabsScroller(detailTabsShellRef.value)
    if (!tabsScroller) return
    const distance = Math.max(tabsScroller.clientWidth * 0.8, 96)
    tabsScroller.scrollBy({
      left: direction === 'left' ? -distance : distance,
      behavior: 'smooth'
    })
    window.setTimeout(updateDetailTabsScrollState, 260)
  }

  function startDetailTabsDrag(event: PointerEvent) {
    if (!(event.target instanceof Element) || !event.target.closest('.el-tabs__nav-scroll')) return
    detailTabsDrag.startDrag(
      event,
      getTabsScroller(detailTabsShellRef.value),
      updateDetailTabsScrollState
    )
  }
</script>

<style scoped>
  .freesia-detail-page {
    width: min(100%, 760px);
    padding: 20px 24px 28px;
    margin: 0 auto;
  }

  .detail-hero {
    padding-bottom: 8px;
  }

  .hero-identity {
    display: grid;
    grid-template-columns: 80px minmax(0, 1fr);
    gap: 16px;
    align-items: center;
  }

  .detail-hero .hero-identity--no-media {
    grid-template-columns: minmax(0, 1fr);
  }

  .detail-hero .hero-identity--no-media .hero-copy {
    min-height: auto;
  }

  .hero-media {
    display: flex;
    flex-direction: column;
    gap: 12px;
    align-items: flex-start;
    min-width: 0;
  }

  .hero-icon {
    display: flex;
    align-items: center;
    justify-content: center;
    width: 80px;
    height: 80px;
    font-size: 32px;
    color: var(--freesia-text-color);
    background: var(--el-fill-color-light);
    border-radius: 8px;
  }

  .hero-copy {
    display: flex;
    flex-direction: column;
    justify-content: center;
    min-width: 0;
    min-height: 80px;
  }

  .hero-title-row {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
    align-items: center;
  }

  .hero-title {
    margin: 0;
    font-size: 24px;
    font-weight: 600;
    line-height: 32px;
    color: var(--freesia-text-color);
    overflow-wrap: anywhere;
  }

  .hero-subtitle {
    margin: 8px 0 0;
    font-size: 14px;
    line-height: 22px;
    color: var(--freesia-text-color-secondary, var(--el-text-color-secondary));
    overflow-wrap: anywhere;
  }

  .detail-tabs {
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

  .detail-tabs :deep(.el-tabs__header) {
    margin-bottom: 2px;
  }

  .tabs-no-anim :deep(.el-tabs__item) {
    transition: none !important;
  }

  @media (width <= 640px) {
    .freesia-detail-page {
      width: 100%;
      padding: 16px 16px 24px;
    }

    .hero-identity {
      grid-template-columns: 64px minmax(0, 1fr);
      gap: 12px;
    }

    .hero-icon {
      width: 64px;
      height: 64px;
      font-size: 28px;
    }

    .hero-copy {
      min-height: 64px;
    }

    .hero-title {
      font-size: 20px;
      line-height: 28px;
    }
  }
</style>
