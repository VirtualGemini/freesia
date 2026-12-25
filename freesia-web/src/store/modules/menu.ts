/** Menu display state. Dynamic route registrations belong to RouteRegistry. */
import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { AppRouteRecord } from '@/types/router'
import { resolveHomePath } from '@/utils/navigation/route'

// Leave empty to resolve the landing page from the current grants.
const HOME_PAGE_PATH = ''

export const useMenuStore = defineStore('menuStore', () => {
  /** 首页路径 */
  const homePath = ref(HOME_PAGE_PATH)
  /** 菜单列表 */
  const menuList = ref<AppRouteRecord[]>([])
  /** 菜单宽度 */
  const menuWidth = ref('')
  /**
   * 设置菜单列表
   * @param list 菜单路由记录数组
   */
  const setMenuList = (list: AppRouteRecord[]) => {
    menuList.value = list
    setHomePath(HOME_PAGE_PATH || resolveHomePath(list))
  }

  /**
   * 获取首页路径
   * @returns 首页路径字符串
   */
  const getHomePath = () => homePath.value

  /**
   * 设置主页路径
   * @param path 主页路径
   */
  const setHomePath = (path: string) => {
    homePath.value = path
  }

  return {
    menuList,
    menuWidth,
    setMenuList,
    getHomePath,
    setHomePath
  }
})
