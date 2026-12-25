import assert from 'node:assert/strict'
import { test } from 'node:test'
import {
  STORAGE_TYPES as types,
  createDefaultForm,
  storageForm,
  storagePayload,
  storageValidationError
} from './storage-form.ts'

const settings = (form) => JSON.parse(storagePayload(form).config)

test('local and database commands only include fields belonging to that storage', () => {
  const form = createDefaultForm()
  form.name = '  Images  '
  form.password = 'other'
  assert.equal(storagePayload(form).name, 'Images')
  assert.deepEqual(settings(form), { basePath: 'uploads' })
  form.basePath = '  '
  assert.match(storageValidationError(form, 'create'), /enterBasePath$/)
  form.storage = types.DB
  assert.equal(storageValidationError(form, 'create'), undefined)
  assert.deepEqual(settings(form), {})
})

test('FTP and SFTP preserve stored credentials unless a complete replacement is entered', () => {
  for (const storage of [types.FTP, types.SFTP]) {
    const form = storageForm({
      storage,
      config: { host: 'example.test', basePath: '/data', username: 'hidden', password: 'hidden' }
    })
    assert.equal(form.port, storage === types.SFTP ? 22 : 21)
    if (storage === types.SFTP) assert.match(storageValidationError(form, 'edit'), /enterHostKey$/)
    form.hostKey = 'public'
    assert.equal(storageValidationError(form, 'edit'), undefined)
    assert.equal(settings(form).username, undefined)
    assert.equal(settings(form).password, undefined)
    assert.equal(settings(form).mode, storage === types.FTP ? 'Passive' : undefined)
    assert.equal(settings(form).hostKey, storage === types.SFTP ? 'public' : undefined)
    assert.match(storageValidationError(form, 'create'), /completeUsernameAndPassword$/)
    form.username = 'new'
    assert.match(storageValidationError(form, 'edit'), /completeUsernameAndPassword$/)
    form.password = ' new '
    assert.equal(storageValidationError(form, 'edit'), undefined)
    assert.equal(settings(form).password, ' new ')
  }
})

test('S3 keeps write-only keys out of edit state and only clears a session token explicitly', () => {
  const form = storageForm({
    storage: types.S3,
    config: {
      endpoint: 'https://example.test',
      bucket: 'test',
      accessKey: 'hidden',
      accessSecret: 'hidden',
      sessionToken: 'hidden'
    }
  })
  assert.equal(storageValidationError(form, 'edit'), undefined)
  assert.deepEqual(settings(form), {
    endpoint: 'https://example.test',
    bucket: 'test',
    basePath: '',
    enablePathStyleAccess: false
  })
  assert.match(storageValidationError(form, 'create'), /completeAccessKeyAndSecret$/)
  form.clearSessionToken = true
  assert.equal(settings(form).clearSessionToken, true)
  form.accessKey = 'new'
  assert.match(storageValidationError(form, 'edit'), /completeAccessKeyAndSecret$/)
  form.accessSecret = ' new '
  assert.equal(storageValidationError(form, 'edit'), undefined)
  assert.equal(settings(form).accessSecret, ' new ')
})
