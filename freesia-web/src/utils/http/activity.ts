const SLOT = 'freesia-admin-activity'
const INTERVAL = 60_000
const actions = ['pointerdown', 'click', 'keydown', 'wheel'] as const

function coolingDown(next: number, now: number) {
  return next > now && next - now <= INTERVAL
}

export function clearActivityThrottle() {
  try {
    localStorage.removeItem(SLOT)
  } catch {
    // Storage failures must not prevent logout. A new session ignores the previous slot.
  }
}

/** One shared cooldown per session, independent of auth locks and Access rotation. */
export function observeActivity(
  page: Document,
  currentSession: () => string | undefined,
  send: () => Promise<void>
) {
  let owner = ''
  let next = 0
  let stopped = false

  function onAction(event: Event) {
    if (event.isTrusted) return report()
  }

  async function report() {
    if (stopped || page.visibilityState !== 'visible') return
    try {
      const id = currentSession()
      if (!id || !navigator.locks?.request) return
      if (owner === id && coolingDown(next, Date.now())) return
      await navigator.locks.request(SLOT, () => {
        if (stopped || page.visibilityState !== 'visible' || currentSession() !== id) return
        const [session, until] = (localStorage.getItem(SLOT) || '').split(':')
        const time = Date.now()
        owner = id
        next = Number(until)
        if (session === id && coolingDown(next, time)) return
        next = time + INTERVAL
        localStorage.setItem(SLOT, `${id}:${next}`)
        // Release the lock before awaiting I/O. A failed attempt waits for a new user action.
        void send().catch(() => {})
      })
    } catch {
      // Unavailable storage or locks must not interrupt the user's original action.
    }
  }

  for (const type of actions)
    page.addEventListener(type, onAction, { capture: true, passive: true })
  function stop() {
    stopped = true
    for (const type of actions) page.removeEventListener(type, onAction, true)
  }
  return { stop, report }
}
