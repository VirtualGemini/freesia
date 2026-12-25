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

        <FreesiaDrawerTabs
          v-model="activeTab"
          variant="detail"
          :tab-transition-ready="tabTransitionReady"
        >
          <slot />
        </FreesiaDrawerTabs>
      </div>
    </ElScrollbar>
  </ElDrawer>
</template>

<script setup lang="ts">
  import { useViewportSize } from '@/hooks/core/useViewportSize'
  import FreesiaDrawerTabs from '@/components/core/layouts/freesia-drawer-tabs/index.vue'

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
  const { width } = useViewportSize()
  const activeTab = ref(props.firstTab)
  const tabTransitionReady = ref(false)
  const drawerSize = computed(() => {
    if (width.value <= 640) return '100%'
    if (width.value <= 960) return '86%'
    return '760px'
  })

  watch([visible, () => props.firstTab], ([open]) => {
    if (open) activeTab.value = props.firstTab
    else tabTransitionReady.value = false
  })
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
