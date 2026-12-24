declare namespace Api {
  namespace SecurityV2 {
    type Factor = 'totp' | 'email' | 'recovery'
    interface Device {
      sessionId: string
      current: boolean
      active: boolean
      signedInAt: string | null
      lastUsedAt: string | null
      browser: string | null
      os: string | null
      deviceType: string | null
      countryCode: string | null
      countryName: string | null
      provinceName: string | null
      cityName: string | null
    }
    interface Status {
      email: string | null
      emailMasked: string | null
      emailVerifiedAt: string | null
      lastPasswordChangeAt: string | null
      mfa: { email: boolean; totp: boolean }
      emailLoginEligible: boolean
      recoveryRemaining: number
      securityVersion: number
    }
    interface ProofInput {
      currentPassword?: string
      factor?: Factor
      code?: string
      purpose?: string
    }
    interface Proof {
      proofTicket: string
      expiresInSeconds: number
    }
    interface ProvisionInput extends ProofInput {
      mode?: 'enable'
    }
    interface Provision extends Proof {
      secret: string
      otpAuthUri: string
      issuer: string
      accountName: string
      digits: number
      periodSeconds: number
      algorithm: string
    }
    interface Confirm {
      proofTicket: string
      code: string
    }
    interface Recovery {
      recoveryCodes: string[]
      requiresLogin: boolean
    }
    type NotificationResult =
      | import('@/api/mailRecord').MailExecutionResult
      | 'NOT_REQUIRED'
      | 'UNCONFIRMED'
    interface Changed {
      changed: boolean
      requiresLogin: boolean
      notification: NotificationResult
    }
    interface EmailFactor extends ProofInput {
      enabled: boolean
    }
    interface PasswordChange extends ProofInput {
      newPassword: string
      confirmPassword: string
      proofTicket?: string
    }
  }
}
