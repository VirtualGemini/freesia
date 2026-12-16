import { AppRouteRecord } from '@/types/router'

export const settingsRoutes: AppRouteRecord = {
  path: '/settings',
  name: 'Settings',
  component: '/index/index',
  meta: {
    title: '设置',
    icon: 'ri:settings-4-line',
    roles: ['R_SUPER']
  },
  children: [
    {
      path: 'access-control',
      name: 'AccessControl',
      component: '/settings/access-control',
      meta: {
        title: '访问控制',
        keepAlive: true,
        roles: ['R_SUPER'],
        authList: [
          { title: '查看访问控制', authMark: 'settings:access-control:query' },
          { title: '忘记密码管理', authMark: 'settings:access-control:forgot-password' }
        ]
      }
    },
    {
      path: 'verification-settings',
      name: 'VerificationSettings',
      component: '/settings/verification-settings',
      meta: {
        title: '验证设置',
        keepAlive: true,
        roles: ['R_SUPER'],
        authList: [
          { title: '登陆失败锁定管理', authMark: 'settings:verification-settings:login' },
          { title: '验证码错误管理', authMark: 'settings:verification-settings:verify-code' },
          { title: '接口限流管理', authMark: 'settings:verification-settings:captcha' },
          { title: '发码频率管理', authMark: 'settings:verification-settings:send-code' },
          { title: 'MFA 验证失败管理', authMark: 'settings:verification-settings:mfa' }
        ]
      }
    }
  ]
}
