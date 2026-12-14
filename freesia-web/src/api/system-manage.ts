import request from '@/utils/http'
import { $t } from '@/locales'
import { AppRouteRecord } from '@/types/router'

const missingId = {
  account: 'pages.system.account.messages.missingAccountId',
  role: 'pages.system.role.messages.missingRoleId',
  menu: 'pages.system.menu.messages.missingMenuId'
} as const

function requireId(id: string, resource: keyof typeof missingId) {
  const normalizedId = id?.trim()
  if (!normalizedId) {
    throw new Error($t(missingId[resource]))
  }
  return normalizedId
}

// 获取账号列表
export function fetchGetAccountList(params: Api.SystemManage.AccountSearchParams) {
  return request.get<Api.SystemManage.AccountList>({
    url: '/api/account/list',
    params
  })
}

export function fetchCreateAccount(data: Api.SystemManage.AccountSaveCommand) {
  return request.post<string>({
    url: '/api/account',
    data
  })
}

export function fetchUpdateAccount(accountId: string, data: Api.SystemManage.AccountSaveCommand) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}`,
    data
  })
}

export function fetchUpdateAccountProfile(
  accountId: string,
  data: Api.SystemManage.AccountProfileUpdateCommand
) {
  return request.put<boolean>({
    url: `/api/account/${requireId(accountId, 'account')}`,
    data,
    showErrorMessage: false
  })
}

export function fetchAssignableAccountRoles(accountId: string) {
  return request.get<Api.SystemManage.RoleOption[]>({
    url: '/api/role/options',
    params: { accountId: requireId(accountId, 'account') }
  })
}

export function fetchUpdateAccountRoles(
  accountId: string,
  data: { addRoleIds: string[]; removeRoleIds: string[] }
) {
  return request.put<boolean>({
    url: `/api/account/${requireId(accountId, 'account')}/roles`,
    data,
    showErrorMessage: false
  })
}

export function fetchTransferAccountOrganization(accountId: string, organizationId: string | null) {
  return request.put<boolean>({
    url: `/api/account/${requireId(accountId, 'account')}/organization`,
    data: { organizationId },
    showErrorMessage: false
  })
}

export function fetchDeleteAccount(accountId: string, confirmationToken: string) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.del<boolean>({
    url: `/api/account/${normalizedAccountId}`,
    data: { confirmationToken },
    showErrorMessage: false
  })
}

// 批量删除账号
export function fetchBatchDeleteAccount(accountIds: string[], confirmationToken: string) {
  return request.del<boolean>({
    url: '/api/account/delete-batch',
    params: { ids: accountIds },
    paramsSerializer: { indexes: null },
    data: { confirmationToken },
    showErrorMessage: false
  })
}

export interface AccountDeletionPreview {
  confirmationToken: string | null
  expiresAt: string | null
  accounts: Array<{ accountId: string; username: string }>
  blockedAccounts: Array<{ accountId: string; username: string }>
}

export function fetchAccountDeletionPreview(accountIds: string[]) {
  return request.get<AccountDeletionPreview>({
    url: '/api/account/deletion-preview',
    params: { ids: accountIds },
    paramsSerializer: { indexes: null },
    showErrorMessage: false
  })
}

export function fetchChangeAccountStatus(accountId: string, status: 1 | 2 | 3) {
  return request.put<boolean>({
    url: `/api/account/${requireId(accountId, 'account')}/status`,
    data: { status: String(status) },
    showErrorMessage: false
  })
}

export interface AccountStatusPreview {
  accounts: Array<{ accountId: string; username: string; status: string }>
}

export function fetchAccountStatusPreview(accountIds: string[], action: 'enable' | 'disable') {
  return request.get<AccountStatusPreview>({
    url: '/api/account/lifecycle-preview',
    params: { ids: accountIds, action },
    paramsSerializer: { indexes: null },
    showErrorMessage: false
  })
}

export function fetchBatchDisableAccount(accountIds: string[]) {
  return request.put<boolean>({
    url: '/api/account/disable-batch',
    params: { ids: accountIds },
    data: {},
    paramsSerializer: { indexes: null },
    showErrorMessage: false
  })
}

export function fetchGetAccountDetailCard(accountId: string) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.get<Api.SystemManage.AccountDetailCard>({
    url: `/api/account/${normalizedAccountId}/detail-card`
  })
}

// ===== 管理员编辑账号：资料 / 安全 / 第三方 =====

// 编辑账号资料（含头像）
export function fetchAdminUpdateProfile(
  accountId: string,
  data: Api.SystemManage.AdminProfileUpdateCommand
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/profile`,
    data
  })
}

// 重置密码
export function fetchAdminResetPassword(
  accountId: string,
  data: Api.SystemManage.AdminPasswordResetCommand
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/security/password`,
    data,
    showErrorMessage: false
  })
}

// 设置 / 清除安全邮箱（email 为空表示清除）
export function fetchAdminSetSecurityEmail(
  accountId: string,
  data: Api.SystemManage.AdminSecurityEmailCommand
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/security/email`,
    data
  })
}

// 开启 / 关闭邮箱二次验证
export function fetchAdminUpdateMfaEmail(
  accountId: string,
  data: Api.SystemManage.AdminMfaEmailCommand
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/security/mfa/email`,
    data
  })
}

// 关闭 TOTP 二次验证（仅支持关闭）
export function fetchAdminDisableTotp(
  accountId: string,
  data: { reason: string; identityVerified: boolean }
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/security/mfa/totp/disable`,
    data,
    showErrorMessage: false
  })
}

// 设置登录方式（enabledMethods 已开启，disabledMethods 管理员禁用）
export function fetchAdminUpdateLoginMethods(
  accountId: string,
  data: Api.SystemManage.AdminLoginMethodsCommand
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/security/login-methods`,
    data
  })
}

// 开启 / 禁用第三方登录渠道
export function fetchAdminToggleOauthChannel(
  accountId: string,
  channel: string,
  data: Api.SystemManage.AdminOauthChannelCommand
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/third-party/${channel}/disabled`,
    data
  })
}

// 解绑第三方登录渠道（占位，绑定能力未实现）
export function fetchAdminUnbindOauth(accountId: string, channel: string) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.del<boolean>({
    url: `/api/account/${normalizedAccountId}/third-party/${channel}`
  })
}

// 获取角色列表
export function fetchGetRoleList(params: Api.SystemManage.RoleSearchParams) {
  return request.get<Api.SystemManage.RoleList>({
    url: '/api/role/list',
    params
  })
}

export function fetchCreateRole(data: Api.SystemManage.RoleSaveCommand) {
  return request.post<string>({
    url: '/api/role',
    data
  })
}

export function fetchUpdateRole(roleId: string, data: Api.SystemManage.RoleSaveCommand) {
  const normalizedRoleId = requireId(roleId, 'role')
  return request.put<boolean>({
    url: `/api/role/${normalizedRoleId}`,
    data
  })
}

export function fetchDeleteRole(roleId: string, confirmationToken: string) {
  const normalizedRoleId = requireId(roleId, 'role')
  return request.del<boolean>({
    url: `/api/role/${normalizedRoleId}`,
    data: { confirmationToken },
    showErrorMessage: false
  })
}

// 批量删除角色
export function fetchBatchDeleteRole(roleIds: string[], confirmationToken: string) {
  return request.del<boolean>({
    url: '/api/role/delete-batch',
    params: { ids: roleIds },
    paramsSerializer: { indexes: null },
    data: { confirmationToken },
    showErrorMessage: false
  })
}

export interface RoleDeletionImpact {
  confirmationToken: string
  expiresAt: string
  roles: Array<{
    roleId: string
    roleCode: string
    roleName: string
    records: Array<{ accountId: string; username: string; nickname: string | null }>
    visibleCount: number
  }>
  records: Array<{ accountId: string; username: string; nickname: string | null }>
  visibleCount: number
  accountsComplete: boolean
}

// 查询角色绑定的账号（删除前风险提示）
export function fetchRoleBoundAccounts(roleIds: string[]) {
  return request.get<RoleDeletionImpact>({
    url: '/api/role/bound-accounts',
    params: { ids: roleIds },
    paramsSerializer: { indexes: null },
    showErrorMessage: false
  })
}

// 获取角色菜单权限
export function fetchGetRoleMenuPermissions(roleId: string) {
  const normalizedRoleId = requireId(roleId, 'role')
  return request.get<string[]>({
    url: `/api/role/${normalizedRoleId}/menu-permissions`
  })
}

// 保存角色菜单权限
export function fetchUpdateRoleMenuPermissions(
  roleId: string,
  data: Api.SystemManage.RoleMenuPermissionUpdateCommand
) {
  const normalizedRoleId = requireId(roleId, 'role')
  return request.put<boolean>({
    url: `/api/role/${normalizedRoleId}/menu-permissions`,
    data
  })
}

// 获取菜单列表（导航渲染用，仅需登录）
export function fetchGetMenuList() {
  return request.get<AppRouteRecord[]>({
    url: '/api/v3/system/menus/simple'
  })
}

// Shared menu-definition maintenance directory: query M + ALL D.
// Account navigation and G-filtered role options use their own interfaces.
export function fetchGetManagedMenus() {
  return request.get<AppRouteRecord[]>({
    url: '/api/v3/system/menus'
  })
}

export function fetchCreateMenu(data: Api.SystemManage.MenuSaveCommand) {
  return request.post<string>({
    url: '/api/v3/system/menus',
    data
  })
}

export function fetchUpdateMenu(menuId: string, data: Api.SystemManage.MenuSaveCommand) {
  const normalizedMenuId = requireId(menuId, 'menu')
  return request.put<boolean>({
    url: `/api/v3/system/menus/${normalizedMenuId}`,
    data
  })
}

export function fetchDeleteMenu(menuId: string) {
  const normalizedMenuId = requireId(menuId, 'menu')
  return request.del<boolean>({
    url: `/api/v3/system/menus/${normalizedMenuId}`
  })
}

export function fetchAdminDisableEmailMfa(
  accountId: string,
  data: { reason: string; identityVerified: boolean }
) {
  const normalizedAccountId = requireId(accountId, 'account')
  return request.put<boolean>({
    url: `/api/account/${normalizedAccountId}/security/mfa/email/disable`,
    data,
    showErrorMessage: false
  })
}
