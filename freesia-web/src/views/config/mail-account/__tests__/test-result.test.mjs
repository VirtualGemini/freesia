import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readFileSync } from 'node:fs'
import { createSSRApp } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { createI18n } from 'vue-i18n'
import { useMailLabels } from '../../mail-record/presentation.ts'

const json = (path) => JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'))
const sent = {
  acceptance: 'ACCEPTED',
  result: 'SMTP_ACCEPTED',
  recordConfirmed: true,
  auditConfirmed: true,
  attemptCount: 1
}

for (const locale of ['zh', 'en']) {
  const zh = locale === 'zh'
  const messages = {
    ...json(`../../../../locales/langs/${locale}.json`),
    ...json(`../locales/${locale}.json`)
  }
  const i18n = createI18n({ legacy: false, locale, messages: { [locale]: messages } })
  let describe, describeFailure
  const app = createSSRApp({
    setup() {
      const labels = useMailLabels()
      describe = labels.testResult
      describeFailure = labels.testFailure
      return () => null
    }
  })
  await renderToString(app.use(i18n))

  test(`${locale}: a normal test just says to check the inbox`, () => {
    assert.deepEqual(describe(sent), {
      success: true,
      message: zh ? '测试邮件已发送，请查收。' : 'Test email sent. Please check your inbox.'
    })
  })

  test(`${locale}: a failed prerequisite is not a lost reply after sending`, () => {
    const before = describeFailure({ code: 12010, httpStatus: 503, message: 'internal details' })
    assert.equal(before.type, 'error')
    assert.match(before.message, zh ? /未发出/ : /wasn.t sent/i)
    assert.doesNotMatch(before.message, /internal details|查收|inbox/i)
    for (const failure of [{ httpStatus: 503 }, { httpStatus: 408 }, { isNetworkError: true }]) {
      const unknown = describeFailure(failure)
      assert.equal(unknown.type, 'warning')
      assert.match(unknown.message, zh ? /先查收/ : /check your inbox before/i)
      assert.doesNotMatch(unknown.message, /未发出|wasn.t sent/i)
    }
    for (const code of [12004, 12005, 12009]) {
      const rejected = describeFailure({ code, httpStatus: 503, message: 'specific reason' })
      assert.deepEqual(rejected, { type: 'error', message: 'specific reason' })
    }
  })

  test(`${locale}: a sent email stays sent, even if one or both records may be missing`, () => {
    for (const [recordConfirmed, auditConfirmed] of [
      [false, true],
      [true, false],
      [false, false],
      [true, null]
    ]) {
      const { success, message } = describe({ ...sent, recordConfirmed, auditConfirmed })
      assert.equal(success, false)
      assert.match(message, zh ? /测试邮件已发出/ : /test email (was )?sent/i)
      assert.equal(/发送记录|mail records/i.test(message), !recordConfirmed)
      if (!recordConfirmed && auditConfirmed) {
        assert.match(message, zh ? /无需重发/ : /no need to resend/i)
      }
      assert.equal(/操作记录|activity history/i.test(message), !auditConfirmed)
      assert.doesNotMatch(
        message,
        /SMTP|accepted|confirmed|audit|delivered|受理|确认|审计|已送达|邮件服务器/i
      )
    }
  })

  test(`${locale}: uncertain, rejected, partial and queued sends do not say the same thing`, () => {
    for (const result of [
      'ACCEPTANCE_UNKNOWN',
      'EXECUTION_UNCONFIRMED',
      'INTERRUPTED',
      'UNRECOGNIZED'
    ]) {
      const { success, message } = describe({ ...sent, result })
      assert.equal(success, false)
      assert.match(message, zh ? /先查收/ : /check your inbox before/i)
      assert.doesNotMatch(message, /未发出|wasn.t sent|SMTP|UNRECOGNIZED/i)
    }
    for (const result of ['NOT_ACCEPTED_PERMANENT', 'NOT_ACCEPTED_TEMPORARY', 'NOT_ATTEMPTED']) {
      const { success, message } = describe({ ...sent, result })
      assert.equal(success, false)
      assert.match(message, zh ? /未发出/ : /wasn.t sent/i)
    }
    assert.match(
      describe({ ...sent, result: 'PARTIALLY_ACCEPTED' }).message,
      zh ? /部分收件人/ : /some recipients/i
    )
    assert.match(
      describe({ ...sent, result: 'QUEUED' }).message,
      zh ? /等待发送/ : /waiting to be sent/i
    )
    assert.equal(describe({ ...sent, acceptance: 'NOT_ACCEPTED' }).success, false)
  })
}
