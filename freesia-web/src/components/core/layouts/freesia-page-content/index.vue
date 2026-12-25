<!-- 布局内容 -->
<template>
  <div
    class="layout-content"
    :class="{ 'overflow-auto': isFullPage, 'with-page-motion': pageTransition }"
    :style="containerStyle"
  >
    <div id="app-content-header">
      <!-- 节日滚动 -->
      <FreesiaFestivalTextScroll v-if="!isFullPage" />

      <!-- 路由信息调试 -->
      <div
        v-if="isOpenRouteInfo === 'true'"
        class="px-2 py-1.5 mb-3 text-sm text-g-500 bg-g-200 border-full-d rounded-md"
      >
        router meta：{{ route.meta }}
      </div>
    </div>

    <RouterView v-if="isRefresh" v-slot="{ Component, route }" :style="contentStyle">
      <!-- 旧页面离场后再回到顶部，避免退出时闪现上一页的顶部。 -->
      <Transition
        :name="showTransitionMask ? '' : actualTransition"
        mode="out-in"
        appear
        @before-leave="leavingPage = $event"
        @after-leave="finishLeave"
        @leave-cancelled="leavingPage = undefined"
      >
        <KeepAlive :max="10" :exclude="keepAliveExclude">
          <component
            v-if="route.meta.keepAlive"
            class="freesia-page-view"
            :is="Component"
            :key="route.meta.isIframe ? `iframe:${route.path}` : route.path"
          />
          <UncachedPage v-else :key="route.path">
            <component class="freesia-page-view" :is="Component" />
          </UncachedPage>
        </KeepAlive>
      </Transition>
    </RouterView>

    <!-- 全屏页面切换过渡遮罩（用于提升页面切换视觉体验） -->
    <Teleport to="body">
      <div
        v-show="showTransitionMask"
        class="fixed top-0 left-0 z-[2000] w-screen h-screen pointer-events-none bg-box"
      />
    </Teleport>
  </div>
</template>
<script setup lang="ts">
  import { provide, type CSSProperties, type FunctionalComponent } from 'vue'
  import { useRoute } from 'vue-router'
  import { provideSearchBarVisibility } from '@/hooks/core/useSearchBarVisibility'
  import { useCommon } from '@/hooks/core/useCommon'
  import { useAutoLayoutHeight } from '@/hooks/core/useLayoutHeight'
  import { useSettingStore } from '@/store/modules/setting'
  import { useWorktabStore } from '@/store/modules/worktab'

  defineOptions({ name: 'FreesiaPageContent' })

  // KeepAlive 跳过函数式组件，非缓存页面仍随路由卸载，无需额外的 DOM 容器。
  const UncachedPage: FunctionalComponent = (_, { slots }) => slots.default?.()[0]

  const route = useRoute()
  const { scrollToTop } = useCommon()
  const { containerMinHeight } = useAutoLayoutHeight()
  const { pageTransition, containerWidth, refresh } = storeToRefs(useSettingStore())
  const { keepAliveExclude, opened } = storeToRefs(useWorktabStore())
  provideSearchBarVisibility(() => opened.value.map((tab) => tab.path))

  // KeepAlive deactivates the page before its last visible frame.
  const leavingPage = shallowRef<Element>()
  provide('freesia-leaving-page', leavingPage)
  function finishLeave() {
    leavingPage.value = undefined
    scrollToTop()
  }

  const isRefresh = shallowRef(true)
  const isOpenRouteInfo = import.meta.env.VITE_OPEN_ROUTE_INFO
  const showTransitionMask = ref(false)

  // 标记是否是首次加载（浏览器刷新）
  const isFirstLoad = ref(true)

  // 检查当前路由是否需要使用无基础布局模式
  const isFullPage = computed(() => route.matched.some((r) => r.meta?.isFullPage))
  const prevIsFullPage = ref(isFullPage.value)

  // 切换动画名称：首次加载、从全屏返回时不使用动画
  const actualTransition = computed(() => {
    if (isFirstLoad.value) return ''
    if (prevIsFullPage.value && !isFullPage.value) return ''
    return pageTransition.value
  })

  // 监听全屏状态变化，显示过渡遮罩
  watch(isFullPage, (val, oldVal) => {
    if (val !== oldVal) {
      showTransitionMask.value = true
      // 延迟隐藏遮罩，给足时间让页面完成切换
      setTimeout(() => {
        showTransitionMask.value = false
      }, 50)
    }

    nextTick(() => {
      prevIsFullPage.value = val
    })
  })

  const containerStyle = computed(
    (): CSSProperties =>
      isFullPage.value
        ? {
            position: 'fixed',
            top: 0,
            left: 0,
            width: '100%',
            height: '100vh',
            zIndex: 2500,
            background: 'var(--default-bg-color)'
          }
        : {
            maxWidth: containerWidth.value
          }
  )

  const contentStyle = computed(
    (): CSSProperties => ({
      minHeight: containerMinHeight.value
    })
  )

  const reload = () => {
    isRefresh.value = false
    nextTick(() => {
      isRefresh.value = true
    })
  }

  watch(refresh, reload, { flush: 'post' })

  // 组件挂载后标记首次加载完成
  onMounted(() => {
    // 延迟一帧，确保首次渲染完成
    nextTick(() => {
      isFirstLoad.value = false
    })
  })
</script>
