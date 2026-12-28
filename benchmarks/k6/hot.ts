export type Template = { id: string; name: string; subject: string; sendType: string; language: string }

type Payload = {
  revision?: number
  values?: Record<string, string>
  records?: unknown[]
  page?: number
  size?: number
  total?: number
  pages?: number
}

export function validateHot(data: Payload, name: string, records: Template[], products: Record<string, string>) {
  if (name === 'brand') {
    if (data.revision !== 1 || data.values?.productZh !== products.productZh ||
        data.values?.productEn !== products.productEn) throw new Error('Wrong brand revision or language')
    return
  }
  const detail = name === 'builtin'
  const rows = detail ? [data] : data.records
  if (!Array.isArray(rows) || rows.length !== records.length ||
      (!detail && (data.page !== 1 || data.size !== 20 || data.total !== records.length ||
        data.pages !== Math.ceil(records.length / 20)))) {
    throw new Error('Wrong template page')
  }
  records.forEach((expected, i) => {
    const row = rows[i] as Template & { enabled: number; templateType: string; content?: string }
    if (row.templateType !== 'SYSTEM' || row.enabled !== 1 || row.id !== expected.id ||
        row.sendType !== expected.sendType || row.language !== expected.language ||
        row.name !== expected.name || row.subject !== expected.subject ||
        (detail ? typeof row.content !== 'string' || !row.content.includes('{{code}}') : row.content != null)) {
      throw new Error('Wrong template identity, language, subject or content projection')
    }
  })
}
