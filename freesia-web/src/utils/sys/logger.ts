/**
 * 统一日志模块
 *
 * 控制台使用当前界面语言；上报只使用英文诊断和允许的字段。
 *
 * ## 环境策略
 *
 * - 开发环境：全部级别输出到控制台，便于调试
 * - 生产环境：仅 error 输出到控制台；warn / error 交给可注册的上报器
 *
 * ## 分级约定
 *
 * - logger.warn：「已处理」的预期错误（已 ElMessage 提示的业务 HttpError、表单校验失败等）。
 *   生产静默，避免控制台与监控平台被合理范围内的业务噪音淹没。
 * - logger.error：真异常（5xx、网络中断、超时、非 HttpError 的代码异常）。始终可见、可上报。
 *
 * @module utils/sys/logger
 */

import en from '@/locales/langs/console.en.json'
import zh from '@/locales/langs/console.zh.json'

export type LogKey = keyof typeof zh
// Storage and locale discovery can log before vue-i18n is ready. Do not import the app here.
let translate = (key: LogKey): string => zh[key]
export function setLogTranslator(translator: typeof translate): void {
  translate = translator
}
export function logText(key: LogKey): string {
  return translate(key)
}

type LogLevel = 'debug' | 'info' | 'warn' | 'error'
type LogFn = (key: LogKey, ...args: unknown[]) => void
type Reporter = (level: LogLevel, args: unknown[]) => void

const isDev = import.meta.env?.DEV

let reporter: Reporter | null = null

/**
 * 注册生产环境日志上报器
 * @param fn 上报回调；传入 null 可注销
 */
export function setLogReporter(fn: Reporter | null): void {
  reporter = fn
}

// Error messages, route warnings and object dumps can contain translated text or private
// data. Only forward numeric diagnostics and fields explicitly prepared for reporting.
const reportable = new WeakSet<object>()
export function reportFields<T extends Record<string, string | number | boolean | undefined>>(
  fields: T
): T {
  reportable.add(Object.freeze(fields))
  return fields
}

function forReport(value: unknown): boolean {
  return (
    typeof value === 'number' ||
    typeof value === 'boolean' ||
    (typeof value === 'object' && value !== null && reportable.has(value))
  )
}

function write(level: LogLevel, prefix: string[], key: LogKey, args: unknown[]): void {
  if (isDev) {
    console[level](...prefix, logText(key), ...args)
  } else if (level === 'error') {
    console.error(...prefix, logText(key), ...args)
  }

  // Console text follows the live locale. Persisted diagnostics always use English.
  if (!isDev && reporter && (level === 'warn' || level === 'error')) {
    reporter(level, [
      ...prefix.filter((scope) => /^[a-zA-Z0-9_.:[\] -]+$/.test(scope)),
      en[key],
      ...args.filter(forReport)
    ])
  }
}

export interface Logger {
  debug: LogFn
  info: LogFn
  warn: LogFn
  error: LogFn
}

/**
 * 创建带作用域前缀的 logger
 * @param scope 作用域标签（如 '[HTTP]'），作为每条日志的统一前缀
 */
export function createLogger(scope?: string): Logger {
  const prefix = scope ? [scope] : []
  return {
    debug: (key, ...args) => write('debug', prefix, key, args),
    info: (key, ...args) => write('info', prefix, key, args),
    warn: (key, ...args) => write('warn', prefix, key, args),
    error: (key, ...args) => write('error', prefix, key, args)
  }
}

/** 默认 logger（无作用域前缀） */
export const logger = createLogger()
