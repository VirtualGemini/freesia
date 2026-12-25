import { nextTick } from 'vue'
import { useSettingStore } from '@/store/modules/setting'
import { useUserStore } from '@/store/modules/user'
import type { Router } from 'vue-router'
import { setWorktab } from '@/utils/navigation/worktab'
import { setPageTitle } from '@/utils/router'
import NProgress from 'nprogress'
import { useCommon } from '@/hooks/core/useCommon'
import { loadingService } from '@/utils/ui'
import { getPendingLoading, getRouteInitFailed, resetPendingLoading } from './beforeEach'

/** 路由全局后置守卫 */
export function setupAfterEachGuard(router: Router) {
  const { scrollToTop } = useCommon()

  router.afterEach((to, from, failure) => {
    // 等待异步组件加载成功，取消的导航不能留下标签或覆盖当前标题。
    if (!failure) {
      if (useUserStore().isLogin && !getRouteInitFailed()) setWorktab(to)
      setPageTitle(to)
      // 同路径更新不会触发页面离场，仍在这里重置滚动位置。
      if (from.path === to.path) scrollToTop()
    }

    // 关闭进度条
    const settingStore = useSettingStore()
    if (settingStore.showNprogress) {
      NProgress.done()
      // 确保进度条完全移除，避免残影
      setTimeout(() => {
        NProgress.remove()
      }, 600)
    }

    // 关闭 loading 效果
    if (getPendingLoading()) {
      nextTick(() => {
        loadingService.hideLoading()
        resetPendingLoading()
      })
    }
  })
}
