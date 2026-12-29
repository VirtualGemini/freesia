import type { LogKind, OperationLogQuery } from '@/api/log'

export function linkedQuery(query: Record<string, unknown>, kind?: LogKind): OperationLogQuery {
  const params: OperationLogQuery = {}
  const { targetType, targetId } = query
  if (
    kind === 'operation' &&
    targetType === 'LOG_ARCHIVE' &&
    typeof targetId === 'string' &&
    /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(targetId)
  ) {
    params.targetType = targetType
    params.targetId = targetId.toLowerCase()
  }
  for (const field of ['sessionId', 'traceId'] as const) {
    const value = query[field]
    if (typeof value === 'string' && value) params[field] = value
  }
  return params
}
