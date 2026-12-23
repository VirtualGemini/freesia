import type { AppRouteRecordRaw } from '@/utils/router'

export const authenticatedRoutes: AppRouteRecordRaw[] = [
  // Old bookmarks still go through the destination's dynamic menu and session checks.
  { path: '/config/mail-account', redirect: '/mail/mail-account' },
  { path: '/config/mail-template', redirect: '/mail/mail-template' },
  { path: '/config/mail-record', redirect: '/mail/mail-record' },
  { path: '/system/file-manage', redirect: '/storage/file-manage' },
  { path: '/config/file-config', redirect: '/storage/file-config' },
  { path: '/settings/access-control', redirect: '/config/access-control' },
  { path: '/settings/verification-settings', redirect: '/config/verification-settings' },
  // Self-service pages require a session, but do not depend on management menu grants.
  {
    path: '/system/account-center',
    component: () => import('@views/index/index.vue'),
    children: [
      {
        path: '',
        name: 'AccountCenter',
        component: () => import('@views/system/account-center/index.vue'),
        meta: { title: 'menus.accountCenter.title', isHide: true, keepAlive: true, isHideTab: true }
      }
    ]
  }
]
