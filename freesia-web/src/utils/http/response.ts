// Only accept the code/status pairs published by IAM, personal security, mail and files.
// In particular, a 10002 in an unrelated response must never authorize replay.
const businessCodes: Record<number, readonly number[]> = {
  400: [10001, 10015, 10101, 10102, 10103, 10106, 10109, 10114, 12001, 12006, 12012, 12013, 13001],
  401: [10002, 10003],
  403: [10112, 10010, 10020, 12007],
  404: [12002, 13002],
  409: [
    10006, 10008, 10009, 10012, 10013, 10014, 10016, 10017, 10018, 10019, 10104, 10107, 12003,
    12008, 12011, 13003, 13009, 13017
  ],
  410: [13016],
  429: [10004, 10021, 10108],
  502: [13005, 13006, 13007, 13010, 13011, 13012, 13013, 13014],
  503: [10005, 10105, 10110, 10111, 10113, 10115, 12004, 12005, 12009, 12010, 13004, 13008, 13015]
}

// JSON errors produced by the application carry an HTTP status, a trace and R.fail(code, msg).
// A proxy reply (including a 200 with an arbitrary msg) is not a business explanation.
export function errorEnvelope(value: unknown, status: number, trace?: string) {
  if (!value || typeof value !== 'object' || !trace || !/^[A-Za-z0-9_-]{8,64}$/.test(trace)) return
  const { code, msg, data } = value as Record<string, unknown>
  if (status < 400 || status > 599 || data !== null || typeof msg !== 'string' || !msg.trim())
    return
  if (typeof code !== 'number' || !Number.isSafeInteger(code)) return
  if (Object.keys(value).length !== 3 || /[\r\n\u2028\u2029]/.test(msg)) return
  if (code !== status && !businessCodes[status]?.includes(code)) return
  return { code, msg }
}

export function unknownResult(method?: string, url = '') {
  const path = url.split(/[?#]/, 1)[0]
  if (method === 'GET' || method === 'HEAD' || /\/([\w-]*preview|page|get)$/.test(path))
    return 'networkError'
  if (/\/(send-code|send|forgot-password\/code)$/.test(path)) return 'codeUnknown'
  if (/^\/api\/auth\/(login|login-code\/login|mfa\/challenge\/verify|refresh)$/.test(path))
    return 'loginBusy'
  if (path === '/api/auth/forgot-password/reset') return 'recoveryUnknown'
  if (method === 'DELETE' || /\/delete(-batch)?$/.test(path)) return 'deleteUnknown'
  if (
    /\/(test|verify|signed-download|cancel|enable|disable|provision|recovery-codes|logout|sign-out|sign-out-all|confirm|qualification)$/.test(
      path
    )
  )
    return 'actionUnknown'
  return 'saveUnknown'
}
