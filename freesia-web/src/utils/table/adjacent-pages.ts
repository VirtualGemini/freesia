/** Keep only the last successful boundary. Numbered jumps and refreshes always start fresh. */
export function adjacentPages<
  Q extends { current?: number; page?: number; cursor?: string },
  R extends { nextCursor?: string | null }
>(load: (params: Q) => Promise<R>, pageKey: 'current' | 'page' = 'current') {
  let boundary: { current: number; filters: string; cursor: string } | undefined
  let generation = 0

  function reset() {
    generation++
    boundary = undefined
  }

  async function request(params: Q) {
    const current = params[pageKey] ?? 1
    const filters = JSON.stringify(params, (key, value) =>
      key === pageKey || key === '__operationLogQuery' ? undefined : value
    )
    const cursor =
      boundary && current === boundary.current + 1 && filters === boundary.filters
        ? boundary.cursor
        : undefined
    reset()
    const id = generation
    const page = await load({ ...params, cursor })
    if (id === generation && page.nextCursor)
      boundary = { current, filters, cursor: page.nextCursor }
    return page
  }
  return Object.assign(request, { reset })
}
