/** Compare the built entry points, not the package version (which may span many releases). */
function entryAssets(doc: Document) {
  const entry = doc.querySelector('script[type="module"][src]')?.getAttribute('src')
  if (!entry || !/\/assets\/index-[\w-]+\.js$/.test(entry)) return
  const styles = Array.from(doc.querySelectorAll('link[rel="stylesheet"]'), (el) =>
    el.getAttribute('href')
  )
  return [entry, ...styles.filter((href): href is string => !!href)]
}

// Warm the HTTP cache while the prompt is open. Never execute the next build in
// this document or delay a user-initiated reload waiting for speculative work.
function prefetchBuild(base: string, current: string[], latest: string[]) {
  const assets = `${base}assets/`
  for (const path of latest) {
    if (current.includes(path) || !path.startsWith(assets)) continue
    if (!/^index-[\w-]+\.(js|css)$/.test(path.slice(assets.length))) continue
    const link = document.createElement('link')
    link.rel = 'prefetch'
    link.href = path
    link.crossOrigin = 'anonymous'
    document.head.append(link)
  }
}

export function observeWebUpdates(base: string, notify: () => void) {
  // The prompt outlives its observer. Share the guard across remounts and entry bundles
  // until Confirm or Close reloads the document.
  const page = document.documentElement.dataset
  if (page.freesiaUpdatePending) return () => {}
  const current = entryAssets(document) ?? []
  if (!current.length) return () => {}

  let pending = false
  const events = new AbortController()
  const { signal } = events
  const stop = () => {
    events.abort()
    window.clearInterval(timer)
  }
  async function check() {
    if (page.freesiaUpdatePending) return stop()
    if (pending || document.hidden || signal.aborted) return
    pending = true
    const request = new AbortController()
    const abort = () => request.abort()
    signal.addEventListener('abort', abort)
    const timeout = window.setTimeout(abort, 10000)
    let latest: string[] | undefined
    try {
      const response = await fetch(`${base}index.html`, {
        cache: 'no-store',
        redirect: 'error',
        signal: request.signal
      })
      if (!response.ok) return
      const html = await response.text()
      latest = entryAssets(new DOMParser().parseFromString(html, 'text/html'))
    } catch {
      // An outage or a failed import alone is not evidence of a deployment.
      return
    } finally {
      window.clearTimeout(timeout)
      signal.removeEventListener('abort', abort)
      pending = false
    }
    if (latest && latest.join('\n') !== current.join('\n') && !signal.aborted && !document.hidden) {
      stop()
      if (page.freesiaUpdatePending) return
      page.freesiaUpdatePending = 'true'
      notify()
      prefetchBuild(base, current, latest)
    }
  }
  const timer = window.setInterval(check, 60000)
  document.addEventListener('visibilitychange', check, { signal })
  window.addEventListener('online', check, { signal })
  window.addEventListener('vite:preloadError', check, { signal })
  return stop
}
