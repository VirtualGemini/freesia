// Keep custom menu names verbatim, including in installations initialized in another language.
const defaults = new Map<string, string[]>([
  ['LogManagement', ['title', '日志管理', 'Logs', 'Log Management']],
  ['LoginLog', ['login', '登录日志', 'Login logs', 'Login Logs']],
  ['OperationLog', ['operation', '操作日志', 'Operation Logs', '操作审计', 'Operation audit']],
  ['ApiLog', ['api', '访问日志', 'Access Logs', 'API 访问日志', 'API access logs']],
  ['LoginLogDelete', ['loginDelete', '删除登录日志', 'Delete login logs']],
  ['LoginLogClean', ['loginClean', '全部清空登录日志', 'Clear all login logs']],
  [
    'OperationLogDelete',
    ['operationDelete', '删除操作日志', 'Delete operation logs', '删除操作审计']
  ],
  [
    'OperationLogClean',
    ['operationClean', '全部清空操作日志', 'Clear all operation logs', '全部清空操作审计']
  ],
  [
    'ApiLogDelete',
    [
      'apiDelete',
      '删除访问日志',
      'Delete access logs',
      '删除API 访问日志',
      'Delete API access logs'
    ]
  ],
  [
    'ApiLogClean',
    [
      'apiClean',
      '全部清空访问日志',
      'Clear all access logs',
      '全部清空API 访问日志',
      'Clear all API access logs'
    ]
  ]
])

export function logTitleKey(name: string, title: string) {
  const entry = defaults.get(name)
  return entry?.includes(title, 1) ? `menus.log.${entry[0]}` : undefined
}
