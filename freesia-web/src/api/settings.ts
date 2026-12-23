import request from '@/utils/http'

/** 访问控制全局配置 */
export interface AccessControlConfig {
  passwordLoginEnabled: boolean
  emailLoginEnabled: boolean
  forgotPasswordEnabled: boolean
}

/** 获取访问控制配置 */
export function fetchGetAccessControl() {
  return request.get<AccessControlConfig>({
    url: '/api/settings/access-control'
  })
}

export type AccessSwitch = 'password-login' | 'email-login' | 'forgot-password'
export function fetchUpdateAccessControl(key: AccessSwitch, enabled: boolean) {
  return request.put<boolean>({
    url: `/api/settings/access-control/${key}`,
    data: { enabled }
  })
}

/** Password/MFA limits are always enforced; email-code exposes only its error ceiling. */
export interface VerificationPolicyConfig {
  sceneKey: string
  maxAttempts: number
  windowSeconds: number
  recoverySeconds: number
  version: number
}
export type VerificationSceneUpdate = Pick<
  VerificationPolicyConfig,
  'maxAttempts' | 'windowSeconds' | 'recoverySeconds'
>
export interface VerificationIpPolicy {
  maxRequests: number | null
  windowSeconds: number
  version?: number
}
export function fetchGetVerificationSettings() {
  return request.get<VerificationPolicyConfig[]>({ url: '/api/settings/verification-settings' })
}
export function fetchUpdateVerificationScene(sceneKey: string, data: VerificationSceneUpdate) {
  return request.put<boolean>({ url: `/api/settings/verification-settings/${sceneKey}`, data })
}
export function fetchGetVerificationIpPolicy() {
  return request.get<VerificationIpPolicy>({ url: '/api/settings/verification-ip' })
}
export function fetchUpdateVerificationIpPolicy(data: VerificationIpPolicy) {
  return request.put<boolean>({
    url: '/api/settings/verification-ip',
    data: { maxRequests: data.maxRequests, windowSeconds: data.windowSeconds }
  })
}
