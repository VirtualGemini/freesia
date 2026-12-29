import exec from 'k6/execution'
import { Counter, Trend } from 'k6/metrics'
import { input, login, request, target, validate } from './api.ts'

type Stream = { rate: number; marker: string; offset: number }
const { streams, seconds, vus } = input as typeof input & {
  streams: Record<string, Stream>; seconds: number; vus: number
}
const names = Object.keys(streams)
const counters = ['iterations', 'http_reqs', 'dropped_iterations', 'timeouts', 'failures', 'wrong', 'valid']
const trends = ['http_req_duration', 'start_lag_ms', 'finish_ms']
const key = (metric: string, name: string) => metric + '{scenario:' + name + '}'

export const options = {
  scenarios: Object.fromEntries(names.map(name => {
    const { rate, offset } = streams[name]
    // k6 starts at t=0. Stop midway between the last intended and next arrival,
    // not on the timer boundary where a racing tick can add an extra request.
    return [name, {
      executor: 'constant-arrival-rate', rate, timeUnit: '1s', preAllocatedVUs: vus,
      startTime: offset + 'ms', duration: Math.round(seconds * 1000 - 500 / rate) + 'ms',
      gracefulStop: '155s'
    }]
  })),
  // Materialize per-scenario submetrics, including zero drops. Admission is in Python.
  thresholds: Object.fromEntries(names.flatMap(name => [
    ...counters.map(metric => [key(metric, name), ['count>=0']]),
    ...trends.map(metric => [key(metric, name), ['max>=0']])
  ])),
  setupTimeout: '6m',
  summaryTrendStats: ['count', 'p(50)', 'p(95)', 'p(99)', 'max']
}

const outcomes = {
  timeouts: new Counter('timeouts'), failures: new Counter('failures'),
  wrong: new Counter('wrong'), valid: new Counter('valid')
}
const lag = new Trend('start_lag_ms', true)
const finish = new Trend('finish_ms', true)

export function setup() {
  const token = login()
  return { token, paths: Object.fromEntries(names.map(name => [name, target(token, name)])) }
}

export function outcome(res: ReturnType<typeof request>, name: string) {
  if (res.error_code === 1050 || res.error_code === 1211) return 'timeouts'
  if (res.status !== 200) return 'failures'
  try {
    validate(res, name)
    return 'valid'
  } catch {
    return 'wrong'
  }
}

export default function ({ token, paths }: ReturnType<typeof setup>) {
  const { name, startTime, iterationInTest } = exec.scenario
  const { rate, marker, offset } = streams[name]
  lag.add(Math.max(0, Date.now() - startTime - iterationInTest * 1000 / rate))
  const res = request('GET', paths[name], token, undefined, marker)
  outcomes[outcome(res, name)].add(1)
  finish.add(Date.now() - startTime + offset)
}

// Never return setup_data, URLs, headers or raw responses.
export function handleSummary(data: { metrics: Record<string, { values: Record<string, number> }> }) {
  const values = (metric: string, name: string) => data.metrics[key(metric, name)]?.values
  return {
    stdout: JSON.stringify(Object.fromEntries(names.map(name => [name, {
      ...Object.fromEntries(counters.map(metric => [metric, values(metric, name)?.count])),
      latency: values('http_req_duration', name),
      lag: values('start_lag_ms', name),
      finish: values('finish_ms', name)
    }])))
  }
}
