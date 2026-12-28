import { AppRouteRecord } from '@/types/router'

export const configRoutes: AppRouteRecord = {
  path: '/config',
  name: 'Config',
  component: '/index/index',
  meta: {
    title: 'menus.config.title',
    icon: 'ri:settings-3-line'
  },
  children: [
    {
      path: 'access-control',
      name: 'AccessControl',
      component: '/settings/access-control',
      meta: {
        title: 'menus.config.accessControl',
        keepAlive: true,
        roles: ['R_SUPER'],
        authList: [
          { title: '查询访问控制', authMark: 'settings:access-control:query' },
          { title: '账号密码登录管理', authMark: 'settings:access-control:password-login' },
          { title: '邮箱验证码登录管理', authMark: 'settings:access-control:email-login' },
          { title: '忘记密码管理', authMark: 'settings:access-control:forgot-password' }
        ]
      }
    },
    {
      path: 'verification-settings',
      name: 'Verification',
      component: '/settings/verification-settings',
      meta: {
        title: 'menus.config.verification',
        keepAlive: true,
        roles: ['R_SUPER'],
        authList: [
          { title: '查询', authMark: 'system:verification:query' },
          { title: '修改', authMark: 'system:verification:update' }
        ]
      }
    },
    {
      path: 'log-settings',
      name: 'LogSettings',
      component: '/settings/log-settings',
      meta: {
        title: 'menus.config.logSettings',
        keepAlive: true,
        roles: ['R_SUPER'],
        authList: ['query', 'retention', 'cleanup', 'archive'].map((key) => ({
          title: `pages.settings.logs.${key}`,
          authMark: `settings:log:${key}`
        }))
      }
    },
    {
      path: 'brand-settings',
      name: 'BrandSettings',
      component: '/settings/brand-settings',
      meta: {
        title: 'menus.config.brand',
        icon: 'ri:palette-line',
        keepAlive: true,
        roles: ['R_SUPER'],
        authList: [
          { title: '查询品牌配置', authMark: 'settings:brand:query' },
          { title: '编辑品牌配置', authMark: 'settings:brand:update' }
        ]
      }
    }
  ]
}
