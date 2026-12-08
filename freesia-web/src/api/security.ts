import request from '@/utils/http'

export function fetchSecurityStatus() {
  return request.get<Api.User.Security.SecurityStatus>({
    url: '/api/account/security/status'
  })
}

export function fetchPersonalSecurityStatus() {
  return request.get<Api.SecurityV2.Status>({ url: '/api/account/security/status' })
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

export function fetchSendMfaEmailCode(purpose = 'PASSWORD_CHANGE') {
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

export function fetchSendEmailQualificationCode() {
  return request.post<void>({ url: '/api/account/security/email/qualification/send-code' })
}

export function fetchQualifySecurityEmail(code: string) {
  return request.put<Api.SecurityV2.Changed>({
    url: '/api/account/security/email/qualification',
    data: { code }
  })
}

export function fetchChangePersonalPassword(data: Api.SecurityV2.PasswordChange) {
  return request.put<Api.SecurityV2.Changed>({ url: '/api/account/security/password', data })
}
