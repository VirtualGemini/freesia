import request from '@/utils/http'
import { logText } from '@/utils/sys/logger'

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

export function avatarAvailable() {
  return request.get<boolean>({ url: '/api/account/avatar/available', showErrorMessage: false })
}

export function saveAvatar(image: Blob, accountId?: string) {
  return request.post<string>({
    url:
      accountId === undefined
        ? '/api/account/avatar'
        : `/api/account/${encodeURIComponent(accountId)}/avatar`,
    data: image,
    headers: { 'Content-Type': 'application/octet-stream' },
    timeout: 60000
  })
}

const uuid = '[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}'
const avatarPath = new RegExp(`^/api/account/avatar/${uuid}/${uuid}$`)

export function isAvatarPath(path: unknown, accountId?: string): path is string {
  return (
    typeof path === 'string' &&
    avatarPath.test(path) &&
    (accountId === undefined || path.startsWith(`/api/account/avatar/${accountId}/`))
  )
}

export function readAvatar(path: string, signal: AbortSignal) {
  if (!isAvatarPath(path)) throw new Error(logText('invalidAvatarPath'))
  return request.get<Blob>({ url: path, responseType: 'blob', signal, showErrorMessage: false })
}
