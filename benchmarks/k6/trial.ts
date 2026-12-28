import exec from 'k6/execution'
import { Counter, Trend } from 'k6/metrics'
import { input, login, request, target, validate } from './api.ts'

export const options = {
  scenarios: {
    query: {
      executor: 'per-vu-iterations', vus: input.clients, iterations: input.transactions,
      maxDuration: '15m', gracefulStop: '0s'
    }
  },
  setupTimeout: '3m',
  summaryTrendStats: ['count', 'p(50)', 'p(95)', 'p(99)', 'max']
}

const errors = new Counter('invalid_queries')
const latency = new Trend('query_ms', true)
const elapsed = new Trend('elapsed_ms', true)

export function setup() {
  const token = input.name === 'brand' ? '' : login()
  return { token, path: target(token, input.name) }
}

export default function ({ token, path }: ReturnType<typeof setup>) {
  const res = request('GET', path, token, undefined, input.marker)
  let invalid = 0
  try {
    validate(res, input.name)
  } catch {
    invalid = 1
  }
  errors.add(invalid)
  latency.add(res.timings.duration)
  elapsed.add(Date.now() - exec.scenario.startTime)
}

// Whitelist numeric metrics. Never export setup_data: it contains a live token.
export function handleSummary(data: { metrics: Record<string, { values: Record<string, number> }> }) {
  const m = data.metrics
  return {
    stdout: JSON.stringify({
      iterations: m.iterations?.values.count,
      dropped: m.dropped_iterations?.values.count ?? 0,
      errors: m.invalid_queries?.values.count,
      elapsed: m.elapsed_ms?.values.max,
      latency: m.query_ms?.values
    })
  }
}
