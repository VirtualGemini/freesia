import assert from 'node:assert/strict'
import { test } from 'node:test'
import { changeFeedback, sixDigits } from '../security-feedback.ts'
import { securityMessages } from '../security-messages.ts'

test('a pasted code must be exactly six digits, including any leading zeros', () => {
  for (const text of ['', '12345', '1234567', '12345x', ' 123456', '123456 ', '123456\n'])
    assert.equal(sixDigits.test(text), false)
  assert.ok(sixDigits.test('000012'))
})

test('password and email changes produce one result, with a separate explanation only for failed or unknown notices', () => {
  for (const action of ['password', 'email']) {
    for (const state of ['NOT_REQUIRED', 'SMTP_ACCEPTED'])
      assert.deepEqual(changeFeedback(action, state, 'saved'), { type: 'success', key: 'saved' })
    for (const [state, kind] of [
      ['NOT_ACCEPTED_TEMPORARY', 'Failed'],
      ['NOT_ACCEPTED_PERMANENT', 'Failed'],
      ['NOT_ATTEMPTED', 'Failed'],
      ['INTERRUPTED', 'Failed'],
      ['ACCEPTANCE_UNKNOWN', 'Unknown'],
      ['EXECUTION_UNCONFIRMED', 'Unknown'],
      ['UNCONFIRMED', 'Unknown'],
      ['unexpected diagnostic', 'Unknown']
    ]) {
      const feedback = changeFeedback(action, state, 'saved')
      assert.equal(feedback.type, 'warning')
      assert.equal(feedback.key, `security.${action}${kind}`)
      assert.doesNotMatch(JSON.stringify(feedback), /unexpected diagnostic/)
      for (const messages of Object.values(securityMessages))
        assert.ok(messages.security[action + kind])
    }
  }
})
