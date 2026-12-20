import { AppRouteRecord } from '@/types/router'

export const storageRoutes: AppRouteRecord = {
  path: '/storage',
  name: 'StorageManagement',
  component: '/index/index',
  meta: {
    title: 'menus.storage.title',
    icon: 'ri:database-2-line'
  },
  children: [
    {
      path: 'file-manage',
      name: 'FileManage',
      component: '/system/file-manage',
      meta: {
        title: 'menus.storage.files',
        keepAlive: true,
        authList: [
          { title: '查询', authMark: 'system:file:query' },
          { title: '公开与转私有', authMark: 'system:file:publish' },
          { title: '删除', authMark: 'system:file:delete' },
          { title: '下载', authMark: 'system:file:download' },
          { title: '上传', authMark: 'system:file:upload' }
        ]
      }
    },
    {
      path: 'file-config',
      name: 'FileConfig',
      component: '/config/file-config',
      meta: {
        title: 'menus.storage.settings',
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
    }
  ]
}
