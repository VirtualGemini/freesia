/** A delivery record is not proof of whether the notification was sent. */
export function changeFeedback(action: 'password' | 'email', result: string, successKey: string) {
  switch (result) {
    case 'NOT_REQUIRED':
    case 'SMTP_ACCEPTED':
      return { type: 'success', key: successKey } as const
    case 'NOT_ACCEPTED_TEMPORARY':
    case 'NOT_ACCEPTED_PERMANENT':
    case 'NOT_ATTEMPTED':
    case 'INTERRUPTED':
      return { type: 'warning', key: `security.${action}Failed`, reason: result } as const
    case 'ACCEPTANCE_UNKNOWN':
    case 'EXECUTION_UNCONFIRMED':
    case 'PARTIALLY_ACCEPTED':
    case 'QUEUED':
      return { type: 'warning', key: `security.${action}Unknown`, reason: result } as const
    default:
      return { type: 'warning', key: `security.${action}Unknown`, reason: 'UNCONFIRMED' } as const
  }
}

export const sixDigits = /^\d{6}$/
