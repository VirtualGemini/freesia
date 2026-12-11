import type { AppRouteRecordRaw } from '@/utils/router'

// Self-service pages require a session, but do not depend on management menu grants.
export const authenticatedRoutes: AppRouteRecordRaw[] = [
  {
    path: '/system/account-center',
    component: () => import('@views/index/index.vue'),
    children: [
      {
        path: '',
        name: 'AccountCenter',
        component: () => import('@views/system/account-center/index.vue'),
        meta: { title: '账号中心', isHide: true, keepAlive: true, isHideTab: true }
      }
    ]
  }
]
