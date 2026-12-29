import exec from 'k6/execution'
import { Counter, Trend } from 'k6/metrics'
import { slot, stages } from './steps.ts'
import { createGroup, input, login, request, response, target, validate } from './api.ts'

type Stream = { rate: number; marker?: string; markers?: string[]; offset: number }
const { streams, seconds, vus, steps } = input as typeof input & {
  streams: Record<string, Stream>; seconds: number; vus: number; steps?: number[]
}
const names = Object.keys(streams)
const counters = ['iterations', 'http_reqs', 'dropped_iterations', 'timeouts', 'failures', 'wrong', 'valid']
const trends = ['http_req_duration', 'start_lag_ms', 'finish_ms']
const tags = (name: string, i?: number) =>
  '{scenario:' + name + (i === undefined ? '' : ',step:' + i) + '}'
const groups = names.flatMap(name => [tags(name), ...(steps || []).map((_, i) => tags(name, i))])

export const options = {
  scenarios: {
    ...(input.archive ? {
      maintenance: {
        executor: 'shared-iterations', vus: 1, iterations: 1, exec: 'submitArchive',
        startTime: '1s', maxDuration: '155s'
      }
    } : {}),
    ...Object.fromEntries(names.map(name => {
      const { rate, offset } = streams[name]
      if (steps) return [name, {
        executor: 'ramping-arrival-rate', startRate: rate, timeUnit: '1s', preAllocatedVUs: vus,
        stages: stages(rate, seconds, steps), gracefulStop: '155s'
      }]
      // Constant-rate k6 starts at t=0. Stop midway between the last intended and next arrival,
      // not on the timer boundary where a racing tick can add an extra request.
      return [name, {
        executor: 'constant-arrival-rate', rate, timeUnit: '1s', preAllocatedVUs: vus,
        startTime: offset + 'ms', duration: Math.round(seconds * 1000 - 500 / rate) + 'ms',
        gracefulStop: '155s'
      }]
    })),
  },
  // Materialize per-scenario submetrics, including zero drops. Admission is in Python.
  thresholds: Object.fromEntries(groups.flatMap(group => [
    ...counters.map(metric => [metric + group, ['count>=0']]),
    ...trends.map(metric => [metric + group, ['max>=0']])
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
  const writer = input.writerPassword ? login('fixture-writer', input.writerPassword) : ''
  const paths = Object.fromEntries(Object.keys(input.cases).map(name => [name, target(token, name)]))
  const archiver = input.archivePassword ? login('fixture-archiver', input.archivePassword) : ''
  return { token, writer, paths, archiver, origin: exec.instance.currentTestRunDuration }
}

const uuid7 = /^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

// One independent submission, never counted in the eight foreground streams.
export function submitArchive({ archiver }: ReturnType<typeof setup>) {
  if (!input.archive) throw new Error('Missing archive window')
  const res = request('POST', '/log/archives', archiver,
    { ...input.archive.period, configId: input.archiveConfig }, input.archive.marker)
  const id = response(res)
  const trace = res.headers['X-Trace-Id']
  if (typeof id !== 'string' || !uuid7.test(id) || !/^[0-9a-f]{32}$/.test(trace)) {
    throw new Error('Invalid archive response')
  }
  console.log('archive ' + id + ' ' + trace)
}

export function outcome(res: ReturnType<typeof request>, name: string, index: number) {
  if (res.error_code === 1050 || res.error_code === 1211) return 'timeouts'
  if (res.status !== 200) return 'failures'
  try {
    if (name === 'createGroup') {
      const id = response(res)
      const trace = res.headers['X-Trace-Id']
      if (typeof id !== 'string' || !uuid7.test(id) || !/^[0-9a-f]{32}$/.test(trace)) return 'wrong'
      // Only synthetic receipts, sent to the runner through a private tmpfs file.
      console.log(index + ' ' + id + ' ' + trace)
    } else {
      validate(res, name)
    }
    return 'valid'
  } catch {
    return 'wrong'
  }
}

export default function ({ token, writer, paths, origin }: ReturnType<typeof setup>) {
  const { name, startTime, iterationInTest } = exec.scenario
  const { rate, offset } = streams[name]
  let marker = streams[name].marker
  if (steps) {
    const { i, start, due } = slot(rate, seconds, steps, iterationInTest)
    exec.vu.metrics.tags.step = String(i)
    marker = streams[name].markers?.[i]
    origin += start
    lag.add(Math.abs(exec.instance.currentTestRunDuration - origin - due))
  } else {
    lag.add(Math.max(0, Date.now() - startTime - iterationInTest * 1000 / rate))
  }
  if (!marker) throw new Error('Missing stream marker')
  const res = name === 'createGroup'
    ? request('POST', createGroup, writer, {
        name: 'Mixed-' + marker + '-' + iterationInTest, active: 0, sort: iterationInTest
      }, marker)
    : request('GET', paths[name], token, undefined, marker)
  outcomes[outcome(res, name, iterationInTest)].add(1)
  finish.add(steps ? exec.instance.currentTestRunDuration - origin : Date.now() - startTime + offset)
}

// Never return setup_data, URLs, headers or raw responses.
export function handleSummary(data: { metrics: Record<string, { values: Record<string, number> }> }) {
  const summarize = (i?: number) => Object.fromEntries(names.map(name => {
    const values = (metric: string) => data.metrics[metric + tags(name, i)]?.values
    return [name, {
      ...Object.fromEntries(counters.map(metric => [metric, values(metric)?.count])),
      latency: values('http_req_duration'),
      lag: values('start_lag_ms'),
      finish: values('finish_ms')
    }]
  }))
  const totals = summarize()
  return { stdout: JSON.stringify(steps ? { totals, windows: steps.map((_, i) => summarize(i)) } : totals) }
}
