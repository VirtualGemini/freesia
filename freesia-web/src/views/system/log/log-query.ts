import type { BaseLogQuery, LogKind, LogPage, OperationLogQuery } from '@/api/log'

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

/** Only keep the boundary of the current page. A jump or refresh always asks the server again. */
export function adjacentPages<Q extends BaseLogQuery, T>(load: (params: Q) => Promise<LogPage<T>>) {
  let boundary: { current: number; filters: string; cursor: string } | undefined
  let generation = 0
  return async (params: Q) => {
    const { current = 1, ...rest } = params
    const filters = JSON.stringify(rest, (key, value) =>
      key === '__operationLogQuery' ? undefined : value
    )
    const id = ++generation
    const cursor =
      boundary && current === boundary.current + 1 && filters === boundary.filters
        ? boundary.cursor
        : undefined
    boundary = undefined
    const page = await load({ ...params, cursor })
    if (id === generation && page.nextCursor)
      boundary = { current, filters, cursor: page.nextCursor }
    return page
  }
}
