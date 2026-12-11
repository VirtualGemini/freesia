import request from '@/utils/http'

export function fetchPersonalProfile() {
  return request.get<Api.Profile.Detail>({
    url: '/api/account/detail',
    showErrorMessage: false
  })
}

export function savePersonalProfile(data: Api.Profile.Update) {
  return request.put<boolean>({
    url: '/api/account/profile',
    data,
    showErrorMessage: false
  })
}

export function saveAccountTimeZone(timeZone: string | null) {
  return request.put<boolean>({
    url: '/api/account/time-zone',
    data: { timeZone },
    showErrorMessage: false
  })
}

/** Reuse the established language endpoint while keeping errors with the submitting session. */
export function saveAccountLanguage(language: 'zh' | 'en') {
  return request.put<boolean>({
    url: '/api/account/language',
    data: { language },
    showErrorMessage: false
  })
}
