import { AppRouteRecord } from '@/types/router'

export const mailRoutes: AppRouteRecord = {
  path: '/mail',
  name: 'MailManagement',
  component: '/index/index',
  meta: {
    title: 'menus.mail.title',
    icon: 'ri:mail-line'
  },
  children: [
    {
      path: 'mail-account',
      name: 'MailAccount',
      component: '/config/mail-account',
      meta: {
        title: 'menus.mail.mailAccount',
        keepAlive: true,
        authList: [
          { title: '查询', authMark: 'system:mail-account:query' },
          { title: '新增', authMark: 'system:mail-account:create' },
          { title: '编辑', authMark: 'system:mail-account:update' },
          { title: '删除', authMark: 'system:mail-account:delete' },
          { title: '启停', authMark: 'system:mail-account:enable' },
          { title: '指定试发', authMark: 'system:mail-account:test' }
        ]
      }
    },
    {
      path: 'mail-group',
      name: 'MailGroup',
      component: '/config/mail-group',
      meta: {
        title: 'menus.mail.mailGroup',
        keepAlive: true,
        authList: [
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
        title: 'menus.mail.mailTemplate',
        keepAlive: true,
        authList: [
          { title: '查询', authMark: 'system:mail-template:query' },
          { title: '新增', authMark: 'system:mail-template:create' },
          { title: '编辑', authMark: 'system:mail-template:update' },
          { title: '删除', authMark: 'system:mail-template:delete' },
          { title: '启停', authMark: 'system:mail-template:enable' },
          { title: '邮件编辑器', authMark: 'system:mail-template:editor' }
        ]
      }
    },
    {
      path: 'mail-record',
      name: 'MailRecord',
      component: '/config/mail-record',
      meta: {
        title: 'menus.mail.mailRecord',
        keepAlive: true,
        authList: [{ title: '查询', authMark: 'system:mail-record:query' }]
      }
    }
  ]
}
