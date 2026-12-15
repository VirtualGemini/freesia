const statuses = [
  { value: '1', type: 'success', textKey: 'pages.system.account.activeStatus.online' },
  { value: '3', type: 'warning', textKey: 'pages.system.account.activeStatus.away' },
  { value: '2', type: 'info', textKey: 'pages.system.account.activeStatus.offline' }
] as const

export const activeStatusOptions = statuses.map(({ value, textKey }) => ({ value, label: textKey }))

export function getActiveStatusConfig(value?: string | null) {
  return (
    statuses.find((status) => status.value === value) ?? {
      type: 'info' as const,
      textKey: 'common.status.unknown'
    }
  )
}
