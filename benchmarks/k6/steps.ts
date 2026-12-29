// One arrival-rate executor per stream. Keep the same VUs and sessions across
// transitions; waiting for a previous step to drain would hide recovery time.
export function stages(rate: number, seconds: number, steps: number[]) {
  return steps.flatMap((factor, i) => {
    const target = rate * factor
    // Ramping executors schedule their first start one interval in, not at t=0.
    // Include the final boundary tick without admitting the next one.
    const extra = i === steps.length - 1 ? Math.round(500 / target) : 0
    return [{ target, duration: '0s' }, { target, duration: seconds * 1000 + extra + 'ms' }]
  })
}

// Assign by planned start, never response time. After a drop k6 skips no
// iteration IDs, so the runner must discard the whole series in that case.
export function slot(rate: number, seconds: number, steps: number[], iteration: number) {
  for (const [i, factor] of steps.entries()) {
    const count = seconds * rate * factor
    if (iteration < count) {
      return { i, start: i * seconds * 1000, due: (iteration + 1) * 1000 / (rate * factor) }
    }
    iteration -= count
  }
  throw new Error('Unexpected extra arrival')
}
