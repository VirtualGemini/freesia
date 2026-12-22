/** Compare the built entry points, not the package version (which may span many releases). */
function entryAssets(doc: Document) {
  const entry = doc.querySelector('script[type="module"][src]')?.getAttribute('src')
  if (!entry || !/\/assets\/index-[\w-]+\.js$/.test(entry)) return
  const styles = Array.from(doc.querySelectorAll('link[rel="stylesheet"]'), (el) =>
    el.getAttribute('href')
  )
  return [entry, ...styles].join('\n')
}

export function observeWebUpdates(base: string, notify: () => void) {
  const current = entryAssets(document)
  if (!current) return () => {}

  let pending = false
  const events = new AbortController()
  const { signal } = events
  const stop = () => {
    events.abort()
    window.clearInterval(timer)
  }
  async function check() {
    if (pending || document.hidden || signal.aborted) return
    pending = true
    const request = new AbortController()
    const abort = () => request.abort()
    signal.addEventListener('abort', abort)
    const timeout = window.setTimeout(abort, 10000)
    let latest: string | undefined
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
    if (latest && latest !== current && !signal.aborted && !document.hidden) {
      stop()
      notify()
    }
  }
  const timer = window.setInterval(check, 60000)
  document.addEventListener('visibilitychange', check, { signal })
  window.addEventListener('online', check, { signal })
  window.addEventListener('vite:preloadError', check, { signal })
  return stop
}
