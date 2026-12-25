import request from '@/utils/http'

export function fetchPersonalSecurityStatus(
  options: { signal?: AbortSignal; showErrorMessage?: boolean } = {}
) {
  return request.get<Api.SecurityV2.Status>({ url: '/api/account/security/status', ...options })
}

const devicesPath = '/api/account/security/devices'

export function fetchRecentDevices() {
  return request.get<Api.SecurityV2.Device[]>({ url: devicesPath, showErrorMessage: false })
}

export function signOutDevice(sessionId: string) {
  return request.post<void>({ url: `${devicesPath}/sign-out`, data: { sessionId } })
}

export function signOutAllDevices() {
  return request.post<void>({ url: `${devicesPath}/sign-out-all` })
}

export function fetchVerifyEmailRebindProof(data: Api.SecurityV2.ProofInput) {
  return request.post<Api.SecurityV2.Proof>({
    url: '/api/account/security/email/rebind/proof/verify',
    data
  })
}

export function fetchSendEmailRebindCode(data: Api.User.Security.EmailRebindSendCodeCommand) {
  return request.post<void>({
    url: '/api/account/security/email/rebind/send-code',
    data
  })
}

export function fetchRebindEmail(data: Api.User.Security.EmailRebindCommand) {
  return request.put<Api.SecurityV2.Changed>({
    url: '/api/account/security/email/rebind',
    data
  })
}

export function fetchSendMfaEmailCode(
  purpose: 'PASSWORD_CHANGE' | 'EMAIL_DISABLE' | 'EMAIL_BIND' | 'TOTP_ENABLE'
) {
  return request.post<void>({
    url: '/api/account/security/mfa/email/send-code',
    data: { purpose }
  })
}

export function fetchUpdateMfaEmail(data: Api.SecurityV2.EmailFactor) {
  return request.put<Api.SecurityV2.Changed>({
    url: '/api/account/security/mfa/email',
    data
  })
}

export function fetchProvisionMfaTotp(data: Api.SecurityV2.ProvisionInput) {
  return request.post<Api.SecurityV2.Provision>({
    url: '/api/account/security/mfa/totp/provision',
    data
  })
}

export function fetchEnableMfaTotp(data: Api.SecurityV2.Confirm) {
  return request.put<Api.SecurityV2.Recovery>({
    url: '/api/account/security/mfa/totp/enable',
    data
  })
}

export function fetchDisableMfaTotp(data: Api.SecurityV2.ProofInput) {
  return request.put<Api.SecurityV2.Changed>({
    url: '/api/account/security/mfa/totp/disable',
    data
  })
}

export function fetchRegenerateRecoveryCodes(data: Api.SecurityV2.ProofInput) {
  return request.post<Api.SecurityV2.Recovery>({
    url: '/api/account/security/mfa/totp/recovery-codes',
    data
  })
}

export function fetchCancelSecurityProof(proofTicket: string) {
  return request.post<boolean>({
    url: '/api/account/security/proof/cancel',
    data: { proofTicket },
    showErrorMessage: false
  })
}

export function fetchSendEmailQualificationCode(securityVersion: number) {
  return request.post<void>({
    url: '/api/account/security/email/qualification/send-code',
    data: { securityVersion }
  })
}

export function fetchQualifySecurityEmail(code: string, securityVersion: number) {
  return request.put<Api.SecurityV2.Changed>({
    url: '/api/account/security/email/qualification',
    data: { code, securityVersion }
  })
}

export function fetchChangePersonalPassword(data: Api.SecurityV2.PasswordChange) {
  return request.put<Api.SecurityV2.Changed>({ url: '/api/account/security/password', data })
}
