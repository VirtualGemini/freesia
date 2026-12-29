type Recipient = { code: string; role: string; address: string; result: string }
type Message = {
  id: string
  result: string
  purpose: string
  accountId: string
  accountName: string
  attemptCount: number
  targets: Recipient[]
}
export type MailPage = { path: string; previous?: string; page: number; total: number; records: Message[] }

export function validateMail(data: MailPage & { size: number; pages: number; nextCursor?: string }, expected: MailPage) {
  const { page, total, records } = expected
  if (data.page !== page || data.size !== 20 || data.total !== total ||
      data.pages !== Math.ceil(total / 20) || !Array.isArray(data.records) || data.records.length !== records.length) {
    throw new Error('Wrong message page')
  }
  records.forEach((entry, index) => {
    const row = data.records[index]
    if (row.id !== entry.id || row.result !== entry.result || row.purpose !== entry.purpose ||
        row.accountId !== entry.accountId || row.accountName !== entry.accountName ||
        row.attemptCount !== entry.attemptCount || !Array.isArray(row.targets) ||
        row.targets.length !== entry.targets.length) throw new Error('Wrong message or sender')
    entry.targets.forEach((target, i) => {
      const actual = row.targets[i]
      if (actual.code !== target.code || actual.role !== target.role ||
          actual.address !== target.address || actual.result !== target.result) throw new Error('Wrong masked target')
    })
  })
  const cursor = data.nextCursor
  if (page * 20 < total ? typeof cursor !== 'string' || !cursor : cursor != null) {
    throw new Error('Wrong message boundary')
  }
  return cursor || ''
}
