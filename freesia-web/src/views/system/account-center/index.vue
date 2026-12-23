<script setup lang="ts">
  import {
    computed,
    nextTick,
    onMounted,
    onBeforeUnmount,
    onActivated,
    onDeactivated,
    ref,
    shallowRef,
    watch
  } from 'vue'
  import { ArrowLeft, ArrowRight } from '@element-plus/icons-vue'
  import { useWindowSize } from '@vueuse/core'
  import { useRoute, useRouter } from 'vue-router'
  import { useHorizontalDragScroll } from '@/hooks'
  import { fetchPersonalProfile } from '@/api/profile'
  import { useAccountStore } from '@/store/modules/user'
  import { captureSession, isSameSession } from '@/utils/http/browser-session'
  import ProfileTab from './components/tabs/ProfileTab.vue'
  import AccountSecurityTab from './components/tabs/AccountSecurityTab.vue'
  import { useI18n } from 'vue-i18n'
  import { ElMessage } from 'element-plus'

  defineOptions({ name: 'AccountCenter' })

  const { t, locale } = useI18n()
  const { width } = useWindowSize()
  const route = useRoute()
  const router = useRouter()
  const accountStore = useAccountStore()
  const detail = shallowRef<Api.Profile.Detail>()
  const loading = ref(false)
  let generation = 0

  const load = async () => {
    const request = ++generation
    const session = captureSession()
    const accountId = accountStore.activeUserId
    detail.value = undefined
    if (!session || !accountId) {
      loading.value = false
      return
    }
    loading.value = true
    try {
      const current = await fetchPersonalProfile()
      if (
        request !== generation ||
        !isSameSession(session) ||
        accountStore.activeUserId !== accountId ||
        current.accountId !== accountId
      )
        return
      detail.value = current
      accountStore.setProfileInfo(current)
    } catch {
      if (request === generation && isSameSession(session)) {
        ElMessage.error(t('pages.system.accountCenter.messages.loadFailed'))
      }
    } finally {
      if (request === generation) loading.value = false
    }
  }

  const validTabs = ['profile', 'security'] as const
  type TabKey = (typeof validTabs)[number]

  const resolveTab = (raw: unknown): TabKey => {
    const v = String(raw || '')
    if (v === 'basic') return 'profile'
    if (v === 'password') return 'security'
    return (validTabs as readonly string[]).includes(v) ? (v as TabKey) : 'profile'
  }

  const activeTab = ref<TabKey>(resolveTab(route.query.tab))
  const accountCenterTabsShellRef = ref<HTMLElement>()
  const accountCenterTabsScrollable = ref(false)
  const canScrollAccountCenterTabsLeft = ref(false)
  const canScrollAccountCenterTabsRight = ref(false)
  const accountCenterTabsDrag = useHorizontalDragScroll()

  const getAccountCenterTabsScroller = () =>
    accountCenterTabsShellRef.value?.querySelector<HTMLElement>('.el-tabs__nav-scroll')

  const updateAccountCenterTabsScrollState = () => {
    const tabsScroller = getAccountCenterTabsScroller()
    if (!tabsScroller) {
      accountCenterTabsScrollable.value = false
      canScrollAccountCenterTabsLeft.value = false
      canScrollAccountCenterTabsRight.value = false
      return
    }

    const maxScrollLeft = tabsScroller.scrollWidth - tabsScroller.clientWidth
    accountCenterTabsScrollable.value = maxScrollLeft > 1
    canScrollAccountCenterTabsLeft.value = tabsScroller.scrollLeft > 1
    canScrollAccountCenterTabsRight.value = tabsScroller.scrollLeft < maxScrollLeft - 1
  }

  const scrollAccountCenterTabs = (direction: 'left' | 'right') => {
    const tabsScroller = getAccountCenterTabsScroller()
    if (!tabsScroller) return

    const distance = Math.max(tabsScroller.clientWidth * 0.8, 96)
    tabsScroller.scrollBy({
      left: direction === 'left' ? -distance : distance,
      behavior: 'smooth'
    })

    window.setTimeout(updateAccountCenterTabsScrollState, 260)
  }

  const startAccountCenterTabsDrag = (event: PointerEvent) => {
    accountCenterTabsDrag.startDrag(
      event,
      getAccountCenterTabsScroller(),
      updateAccountCenterTabsScrollState
    )
  }

  watch(
    () => route.query.tab,
    (v) => {
      if (route.name !== 'AccountCenter') return
      activeTab.value = resolveTab(v)
    }
  )

  const onTabChange = (val: string | number) => {
    const next = resolveTab(val)
    activeTab.value = next
    router.replace({ query: { ...route.query, tab: next } })
  }

  onMounted(() => {
    nextTick(updateAccountCenterTabsScrollState)
  })

  watch(
    () => accountStore.activeUserId,
    () => void load(),
    { immediate: true, flush: 'sync' }
  )
  let reentering = false
  onDeactivated(() => {
    reentering = true
    generation++
    detail.value = undefined
    loading.value = false
  })
  onActivated(() => {
    if (reentering) {
      reentering = false
      void load()
    }
  })
  onBeforeUnmount(() => {
    generation++
  })

  watch(
    () => [activeTab.value, width.value, locale.value],
    () => {
      nextTick(updateAccountCenterTabsScrollState)
    },
    { immediate: true }
  )

  const onProfileSaved = (saved: Api.Profile.Update | { avatar: string }) => {
    if (!detail.value) return
    detail.value = { ...detail.value, ...saved }
    accountStore.setProfileInfo(detail.value)
  }

  const onDetailUpdated = (patchValue: Partial<Api.Auth.AccountDetail>) => {
    if (!detail.value || !('securityEmail' in patchValue)) return
    detail.value = { ...detail.value, securityEmail: patchValue.securityEmail ?? null }
  }

  // The security tab owns its authoritative factor state and loads it independently.
  const securityDetail = computed<Partial<Api.Auth.AccountDetail>>(() => ({
    accountId: detail.value?.accountId,
    userName: detail.value?.userName,
    securityEmail: detail.value?.securityEmail ?? undefined
  }))
</script>

<template>
  <div class="freesia-account-center-page freesia-full-height">
    <ElCard class="freesia-table-card freesia-account-center-card">
      <div
        ref="accountCenterTabsShellRef"
        class="tab-scroll-shell"
        :class="{ 'is-scrollable': accountCenterTabsScrollable }"
        @click.capture="accountCenterTabsDrag.preventClickAfterDrag"
        @pointercancel="accountCenterTabsDrag.endDrag"
        @pointerdown="startAccountCenterTabsDrag"
        @pointermove="accountCenterTabsDrag.moveDrag"
        @pointerup="accountCenterTabsDrag.endDrag"
      >
        <ElButton
          v-if="accountCenterTabsScrollable"
          :icon="ArrowLeft"
          :disabled="!canScrollAccountCenterTabsLeft"
          link
          size="small"
          class="tab-scroll-nav tab-scroll-nav--left"
          :aria-label="t('common.scrollTabsLeft')"
          @click="scrollAccountCenterTabs('left')"
        />
        <ElTabs
          :model-value="activeTab"
          class="freesia-account-center-tabs tab-scroll-tabs"
          :class="{ 'is-dragging': accountCenterTabsDrag.isDragging.value }"
          @tab-change="onTabChange"
        >
          <ElTabPane :label="t('pages.system.accountCenter.tabs.profile')" name="profile">
            <ProfileTab
              v-if="detail"
              :key="detail.accountId"
              :detail="detail"
              @saved="onProfileSaved"
              @avatar="onProfileSaved({ avatar: $event })"
            />
          </ElTabPane>
          <ElTabPane :label="t('pages.system.accountCenter.tabs.security')" name="security">
            <AccountSecurityTab
              v-if="activeTab === 'security' && detail"
              :key="detail.accountId"
              :detail="securityDetail"
              @detail-updated="onDetailUpdated"
            />
          </ElTabPane>
          <div v-if="loading" v-loading="true" class="absolute inset-0" aria-busy="true" />
        </ElTabs>
        <ElButton
          v-if="accountCenterTabsScrollable"
          :icon="ArrowRight"
          :disabled="!canScrollAccountCenterTabsRight"
          link
          size="small"
          class="tab-scroll-nav tab-scroll-nav--right"
          :aria-label="t('common.scrollTabsRight')"
          @click="scrollAccountCenterTabs('right')"
        />
      </div>
    </ElCard>
  </div>
</template>

<style scoped>
  .freesia-account-center-page {
    width: 100%;
  }

  .freesia-account-center-card :deep(.el-card__body) {
    display: flex;
    flex: 1 0 auto;
    flex-direction: column;
    overflow-y: auto;
  }

  .tab-scroll-shell {
    position: relative;
    display: flex;
    flex-direction: column;
  }

  .tab-scroll-shell,
  .tab-scroll-tabs {
    flex: 1 0 auto;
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

  .freesia-account-center-tabs :deep(.el-tabs__header) {
    margin-bottom: 16px;
  }

  .freesia-account-center-tabs :deep(.el-tabs__nav-wrap::after) {
    height: 1px;
  }
</style>
