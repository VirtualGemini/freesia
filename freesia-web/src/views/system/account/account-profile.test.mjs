import assert from 'node:assert/strict'
import { test } from 'node:test'
import { editableProfile, profileChanges } from '../profile-fields.ts'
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

test('an unrelated save never normalizes stored tags or requests profile permission', () => {
  const card = detail()
  card.profile.tags = ['　书目　']
  const draft = profileDraft(card.profile)
  assert.deepEqual(accountPatch(card, draft, card.account), {})
  draft.tags.push(' 编辑 ')
  assert.deepEqual(accountPatch(card, draft, card.account), { tags: ['书目', '编辑'] })
})

test('both account snapshots reflect nullable display fields after a confirmed save', () => {
  const card = detail()
  const changes = { realName: '林音', nickname: null, remark: null }
  applyAccountPatch(card, changes)
  for (const snapshot of [card.header, card.account]) {
    assert.equal(snapshot.realName, '林音')
    assert.equal(snapshot.nickname, null)
    assert.equal(snapshot.remark, null)
  }
})

test('self-service uses the same sparse profile fields without including account or security values', () => {
  const before = editableProfile({
    username: 'linn',
    securityEmail: 'private@example.test',
    phone: 'desk 22',
    gender: 0,
    tags: ['　书目　']
  })
  const draft = editableProfile(before)
  assert.equal('username' in draft, false)
  assert.equal('securityEmail' in draft, false)
  draft.introduction = ' profile '
  assert.deepEqual(profileChanges(before, draft), { introduction: 'profile' })
  draft.phone = ''
  draft.gender = null
  assert.deepEqual(profileChanges(before, draft), {
    introduction: 'profile',
    phone: null,
    gender: null
  })
})
