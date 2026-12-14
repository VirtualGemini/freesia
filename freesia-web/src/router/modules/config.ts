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
      path: 'file-config',
      name: 'FileConfig',
      component: '/config/file-config',
      meta: {
        title: '存储配置',
        keepAlive: true,
        authList: [
          { title: '查询', authMark: 'system:file-config:query' },
          { title: '新增', authMark: 'system:file-config:create' },
          { title: '编辑', authMark: 'system:file-config:update' },
          { title: '启停', authMark: 'system:file-config:enable' },
          { title: '切换默认存储', authMark: 'system:file-config:master' },
          { title: '测试存储', authMark: 'system:file-config:test' },
          { title: '删除', authMark: 'system:file-config:delete' }
        ]
      }
    },
    {
      path: 'mail-account',
      name: 'MailAccount',
      component: '/config/mail-account',
      meta: {
        title: 'menus.config.mailAccount',
        keepAlive: true,
        authList: [
          { title: '查询', authMark: 'system:mail-account:query' },
          { title: '新增', authMark: 'system:mail-account:create' },
          { title: '编辑', authMark: 'system:mail-account:update' },
          { title: '删除', authMark: 'system:mail-account:delete' },
          { title: '启停', authMark: 'system:mail-account:enable' },
          { title: '指定试发', authMark: 'system:mail-account:test' },
          { title: '查询分组', authMark: 'system:mail-group:query' },
          { title: '新增分组', authMark: 'system:mail-group:create' },
          { title: '编辑分组', authMark: 'system:mail-group:update' },
          { title: '启停分组', authMark: 'system:mail-group:enable' },
          { title: '删除分组', authMark: 'system:mail-group:delete' }
        ]
      }
    },
    {
      path: 'mail-template',
      name: 'EmailTemplate',
      component: '/config/mail-template',
      meta: {
        title: 'menus.config.mailTemplate',
        keepAlive: true,
        authList: [
          { title: '查询', authMark: 'system:mail-template:query' },
          { title: '新增', authMark: 'system:mail-template:create' },
          { title: '编辑', authMark: 'system:mail-template:update' },
          { title: '删除', authMark: 'system:mail-template:delete' },
          { title: '启停', authMark: 'system:mail-template:enable' }
        ]
      }
    },
    {
      path: 'mail-record',
      name: 'MailRecord',
      component: '/config/mail-record',
      meta: {
        title: 'menus.config.mailRecord',
        keepAlive: true,
        authList: [{ title: '查询', authMark: 'system:mail-record:query' }]
      }
    }
  ]
}
