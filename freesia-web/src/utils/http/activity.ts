const SLOT = 'freesia-admin-activity'
const INTERVAL = 60_000
const actions = ['pointerdown', 'click', 'keydown', 'wheel'] as const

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

  async function onAction(event: Event) {
    if (!event.isTrusted || page.visibilityState !== 'visible') return
    try {
      const id = currentSession()
      if (!id || !navigator.locks?.request) return
      const now = Date.now()
      if (owner === id && next > now && next - now <= INTERVAL) return
      await navigator.locks.request(SLOT, () => {
        if (stopped || page.visibilityState !== 'visible' || currentSession() !== id) return
        const [session, until] = (localStorage.getItem(SLOT) || '').split(':')
        const time = Date.now()
        owner = id
        next = Number(until)
        if (session === id && next > time && next - time <= INTERVAL) return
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
  return () => {
    stopped = true
    for (const type of actions) page.removeEventListener(type, onAction, true)
  }
}
