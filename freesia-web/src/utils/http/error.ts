/**
 * HTTP 错误处理模块
 *
 * 提供统一的 HTTP 请求错误处理机制
 *
 * ## 主要功能
 *
 * - 自定义 HttpError 错误类，封装错误信息、状态码、时间戳等
 * - 错误拦截和转换，将 Axios 错误转换为标准的 HttpError
 * - 错误消息国际化处理，根据状态码返回对应的多语言错误提示
 * - 错误日志记录，便于问题追踪和调试
 * - 错误和成功消息的统一展示
 * - 类型守卫函数，用于判断错误类型
 *
 * ## 使用场景
 *
 * - HTTP 请求拦截器中统一处理错误
 * - 业务代码中捕获和处理特定错误
 * - 错误日志收集和上报
 *
 * @module utils/http/error
 */
import { AxiosError } from 'axios'
import { errorEnvelope, unknownResult } from './response'
import { ApiStatus } from './status'
import { $t } from '@/locales'
import { logger, reportFields } from '@/utils/sys/logger'

// 错误响应接口
export interface ErrorResponse {
  /** 错误状态码 */
  code: number
  /** 错误消息 */
  msg: string
  /** 错误附加数据 */
  data?: unknown
}

// 错误日志数据接口
export interface ErrorLogData {
  /** 错误状态码 */
  code: number
  httpStatus?: number
  traceId?: string
  /** 错误发生时间戳 */
  timestamp: string
  /** 请求 URL */
  url?: string
  /** 请求方法 */
  method?: string
}

// 自定义 HttpError 类
export class HttpError extends Error {
  public readonly cancelled: boolean
  public readonly abnormal: boolean
  public readonly code: number
  public readonly httpStatus?: number
  public readonly traceId?: string
  public readonly data?: unknown
  public readonly timestamp: string
  public readonly url?: string
  public readonly method?: string
  /** 是否为网络层错误（无响应：断网、跨域、DNS 等），用于日志分级 */
  public readonly isNetworkError: boolean

  constructor(
    message: string,
    code: number,
    options?: {
      cancelled?: boolean
      abnormal?: boolean
      data?: unknown
      url?: string
      method?: string
      isNetworkError?: boolean
      httpStatus?: number
      traceId?: string
    }
  ) {
    super(message)
    this.name = 'HttpError'
    this.cancelled = options?.cancelled ?? false
    this.abnormal = options?.abnormal ?? false
    this.code = code
    this.httpStatus = options?.httpStatus
    this.traceId = options?.traceId
    this.data = options?.data
    this.timestamp = new Date().toISOString()
    this.url = options?.url
    this.method = options?.method
    this.isNetworkError = options?.isNetworkError ?? false
  }

  public toLogData(): ErrorLogData {
    return reportFields({
      code: this.code,
      httpStatus: this.httpStatus,
      traceId: this.traceId,
      timestamp: this.timestamp,
      url: this.url?.split(/[?#]/, 1)[0],
      method: this.method
    })
  }
}

/** Do not expose a proxy status text or raw response, even for callers with their own UI. */
export function responseError(
  value: unknown,
  status: number,
  traceId: string | undefined,
  method: string | undefined,
  url: string | undefined
): HttpError {
  method = method?.toUpperCase()
  if (!traceId || !/^[A-Za-z0-9_-]{8,64}$/.test(traceId)) traceId = undefined
  const business = errorEnvelope(value, status, traceId)
  const fallback: Record<number, string> = {
    400: 'checkInput',
    401: 'unauthorized',
    403: 'forbidden',
    404: 'notFound',
    405: 'contactAdmin',
    406: 'contactAdmin',
    409: 'conflict',
    413: 'tooLarge',
    415: 'contactAdmin',
    429: 'tooFrequent',
    500: 'serviceUnavailable',
    501: 'contactAdmin',
    502: 'serviceUnavailable',
    503: 'serviceUnavailable'
  }
  const code = business?.code ?? status
  // Do not turn a lost write response into a confirmed failure. Field validation and
  // recognized business codes are localized by the application, not the proxy.
  const reason =
    (!business && status >= 500 ? undefined : fallback[status]) ?? unknownResult(method, url)
  const message =
    business && (code !== status || code === 400) ? business.msg : $t(`httpMsg.${reason}`)
  return new HttpError(message, code, {
    httpStatus: status,
    traceId,
    url,
    method,
    abnormal: !business
  })
}

export function handleError(error: AxiosError<ErrorResponse>): never {
  const method = error.config?.method?.toUpperCase()
  const url = error.config?.url
  if (error.response) {
    const { data, status, headers } = error.response
    throw responseError(data, status, headers['x-trace-id'], method, url)
  }
  const cancelled = error.code === 'ERR_CANCELED'
  const timedOut = error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT'
  throw new HttpError(
    $t(`httpMsg.${unknownResult(method, url)}`),
    timedOut ? 408 : ApiStatus.error,
    {
      method,
      url,
      cancelled,
      isNetworkError: !cancelled
    }
  )
}

/**
 * 是否为服务端 / 网络 / 超时类错误（真故障，需在生产环境也可见、可上报）
 * @param error 错误对象
 */
function isServerLevelError(error: HttpError): boolean {
  return (
    error.isNetworkError ||
    ((error.httpStatus ?? error.code) >= ApiStatus.internalServerError &&
      (error.httpStatus ?? error.code) < 600) ||
    error.code === ApiStatus.requestTimeout
  )
}

const logged = new WeakSet<HttpError>()

/**
 * 显示错误消息
 *
 * 错误经此函数提示用户后即视为「已处理」，按性质分级记录：
 * - 服务端 / 网络 / 超时类是真故障 → logger.error（生产可见、可上报）
 * - 普通 4xx / 业务校验 → logger.warn；授权范围检查被拒时保留排查所需的请求编号
 *
 * @param error 错误对象
 * @param showMessage 是否显示错误消息
 */
export function showError(error: HttpError, showMessage: boolean = true): void {
  if (showMessage && !error.cancelled) ElMessage.error(error.message)
  if (logged.has(error)) return
  logged.add(error)
  if (error.cancelled) {
    logger.warn('httpCancelled', error.toLogData())
    return
  }
  if (error.abnormal) logger.error('invalidResponse', error.toLogData())
  else if (error.code === 10011) logger.error('roleScopeDenied', error.toLogData())
  else if (isServerLevelError(error) || [405, 406, 415].includes(error.code)) {
    logger.error('httpFailed', error.toLogData())
  } else {
    logger.warn('httpFailed', error.toLogData())
  }
}

/**
 * 显示成功消息
 * @param message 成功消息
 * @param showMessage 是否显示消息
 */
export function showSuccess(message: string, showMessage: boolean = true): void {
  if (showMessage) {
    ElMessage.success(message)
  }
}

/**
 * 判断是否为 HttpError 类型
 * @param error 错误对象
 * @returns 是否为 HttpError 类型
 */
export const isHttpError = (error: unknown): error is HttpError => {
  return error instanceof HttpError
}
