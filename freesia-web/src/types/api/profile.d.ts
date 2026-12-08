declare namespace Api {
  namespace Auth {
    interface AccountInfo {
      nickname?: string | null
      timeZone?: string | null
    }
  }

  namespace Profile {
    interface Fields {
      realName: string | null
      nickname: string | null
      email: string | null
      phone: string | null
      gender: number | null
      address: string | null
      introduction: string | null
      signature: string | null
      position: string | null
      company: string | null
      tags: string[]
    }

    type Detail = Omit<Auth.AccountInfo, 'email' | 'phone' | 'avatar' | 'nickname'> &
      Fields & {
        avatar: string | null
        language: 'zh' | 'en'
        timeZone: string | null
        securityEmail: string | null
        organizationId: string | null
        organizationName: string | null
      }

    /** Omitted fields stay unchanged; null and blank text clear a field. */
    type Update = Partial<Fields>
  }
}
