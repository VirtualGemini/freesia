export function isPendingEmail(email?: string | null, verifiedAt?: string | null) {
  return Boolean(email && !verifiedAt)
}

/** Match the mailbox syntax accepted when assigning or binding a security address. */
export function validSecurityEmail(value: string) {
  const email = value.trim().toLowerCase()
  if (email.length > 254 || email.indexOf('@') > 64) return false
  return /^[a-z0-9_%+-]+(?:\.[a-z0-9_%+-]+)*@(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$/.test(
    email
  )
}
