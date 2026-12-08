import type { MailAccount, MailAccountSaveCommand, MailFlag } from '@/api/mail'

export const opposite = (value: MailFlag): MailFlag => (value === 1 ? 0 : 1)
export const stripAddressSpaces = (value: string) => value.replace(/^ +| +$/g, '')

/** One bare ASCII address. The authoritative SMTP/address validation remains on the server. */
export function isMailAddress(input: string): boolean {
  const address = stripAddressSpaces(input)
  const [local, domain, extra] = address.split('@')
  return (
    extra === undefined &&
    !!local &&
    !!domain &&
    address.length <= 254 &&
    /^[\x21-\x7e]+$/.test(address) &&
    local.length <= 64 &&
    local.split('.').every((part) => /^[a-zA-Z0-9!#$%&'*+/=?^_`{|}~-]+$/.test(part)) &&
    domain.length <= 253 &&
    domain.split('.').every((part) => /^[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?$/.test(part))
  )
}

export function accountForm(account?: MailAccount) {
  return {
    name: account?.name ?? '',
    groupId: account?.groupId ?? '',
    username: account?.username ?? '',
    password: '',
    fromAddress: account?.fromAddress ?? '',
    fromName: account?.fromName ?? '',
    replyTo: account?.replyTo ?? '',
    host: account?.host ?? '',
    port: account?.port,
    sslEnabled: account?.sslEnabled ?? (1 as MailFlag),
    priority: account?.priority ?? 100,
    enabled: account ? account.enabled === 1 : true,
    remark: account?.remark ?? ''
  }
}

export function accountFields(
  form: ReturnType<typeof accountForm>,
  port: number
): MailAccountSaveCommand {
  return {
    name: form.name.trim(),
    groupId: form.groupId,
    username: form.username.trim(),
    ...(form.password === '' ? {} : { password: form.password }),
    fromAddress: stripAddressSpaces(form.fromAddress),
    fromName: form.fromName.trim(),
    replyTo: stripAddressSpaces(form.replyTo) || null,
    host: form.host.trim(),
    port,
    sslEnabled: form.sslEnabled,
    starttls: opposite(form.sslEnabled),
    priority: form.priority,
    remark: form.remark.trim() || null
  }
}
