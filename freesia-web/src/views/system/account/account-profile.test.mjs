import assert from 'node:assert/strict'
import { test } from 'node:test'
import { accountPatch, applyAccountPatch, profileDraft } from './account-profile.ts'

function detail() {
  return {
    header: { username: 'linn' },
    account: { username: 'linn', remark: 'Office', roleCodes: ['READER'] },
    profile: {
      nickname: 'Lin',
      gender: 0,
      displayEmail: 'office@example.test',
      displayMobile: 'desk 22',
      tags: ['A']
    }
  }
}

test('editing one field leaves untouched contacts, gender zero and independent commands alone', () => {
  const card = detail()
  const draft = profileDraft(card.profile)
  draft.tags.push(' A ', ' ')
  draft.nickname = ' Lin '
  assert.deepEqual(accountPatch(card, draft, card.account), {})
  draft.position = ' Editor '
  assert.deepEqual(accountPatch(card, draft, card.account), { position: 'Editor' })
  assert.deepEqual(card.profile.tags, ['A'])
})

test('clears stay explicit, and retrying a later command does not replay saved fields', () => {
  const card = detail()
  const account = { username: 'lin.new', remark: '' }
  const draft = {
    ...profileDraft(card.profile),
    email: ' ',
    gender: null,
    tags: [],
    phone: 'desk 23'
  }
  const patch = accountPatch(card, draft, account)
  assert.deepEqual(patch, {
    ...account,
    remark: null,
    email: null,
    gender: null,
    tags: [],
    phone: 'desk 23'
  })
  applyAccountPatch(card, patch)
  assert.equal(card.profile.displayEmail, null)
  assert.equal(card.profile.displayMobile, 'desk 23')
  assert.equal(card.header.username, 'lin.new')
  assert.deepEqual(accountPatch(card, draft, account), {})
  assert.deepEqual(card.account.roleCodes, ['READER'])
})
