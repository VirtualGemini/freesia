import { computed, shallowRef } from 'vue'

const SCREEN_LOCK_KEY = 'freesia-admin:screen-lock:v1'
type Cover = { session: string; salt: string; verifier: string }

// A UI cover only. The session identifier scopes it, never authorizes a request.
async function derive(password: string, salt: string) {
  const encoder = new TextEncoder()
  const material = await crypto.subtle.importKey('raw', encoder.encode(password), 'PBKDF2', false, [
    'deriveBits'
  ])
  const bits = await crypto.subtle.deriveBits(
    { name: 'PBKDF2', hash: 'SHA-256', salt: encoder.encode(salt), iterations: 600000 },
    material,
    256
  )
  return btoa(String.fromCharCode(...new Uint8Array(bits)))
}

type TabStorage = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>

export function createScreenLock(storage: () => TabStorage = () => sessionStorage) {
  const cover = shallowRef<Cover>()
  const isLock = computed(() => !!cover.value)
  let session = ''

  function clear() {
    session = ''
    cover.value = undefined
    discardSavedCover()
  }

  function discardSavedCover() {
    try {
      storage().removeItem(SCREEN_LOCK_KEY)
    } catch {
      // Browser storage failures must not interrupt logout or account changes.
    }
  }

  function restore(owner: string) {
    if (owner === session) return
    cover.value = undefined
    session = owner
    try {
      const saved = storage().getItem(SCREEN_LOCK_KEY)
      if (!saved) return
      const value: unknown = JSON.parse(saved)
      if (
        value &&
        typeof value === 'object' &&
        'session' in value &&
        value.session === owner &&
        'salt' in value &&
        typeof value.salt === 'string' &&
        value.salt.length === 36 &&
        'verifier' in value &&
        typeof value.verifier === 'string' &&
        /^[A-Za-z0-9+/]{43}=$/.test(value.verifier)
      ) {
        cover.value = { session: owner, salt: value.salt, verifier: value.verifier }
        return
      }
    } catch {
      // A damaged tab-local value must not interrupt normal account restoration.
    }
    discardSavedCover()
  }

  async function lock(password: string) {
    const owner = session
    if (!owner || cover.value) return
    const salt = crypto.randomUUID()
    const verifier = await derive(password, salt)
    if (owner !== session || cover.value) return
    const value = { session, salt, verifier }
    storage().setItem(SCREEN_LOCK_KEY, JSON.stringify(value))
    cover.value = value
  }

  async function unlock(password: string) {
    const current = cover.value
    if (!current) return false
    const verifier = await derive(password, current.salt)
    if (cover.value !== current || verifier !== current.verifier) return false
    storage().removeItem(SCREEN_LOCK_KEY)
    cover.value = undefined
    return true
  }

  return { isLock, restore, clear, lock, unlock }
}
