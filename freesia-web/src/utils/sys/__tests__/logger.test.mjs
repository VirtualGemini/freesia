import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readFileSync } from 'node:fs'
import { createLogger, setLogReporter, setLogTranslator } from '../logger.ts'

const dictionary = (locale) =>
  JSON.parse(
    readFileSync(new URL(`../../../locales/langs/console.${locale}.json`, import.meta.url), 'utf8')
  )
const en = dictionary('en')
const zh = dictionary('zh')

test('changing the console language does not change reports or forward raw exceptions', (context) => {
  const errors = context.mock.method(console, 'error', () => {})
  const reports = []
  setLogReporter((level, args) => reports.push({ level, args }))
  context.after(() => {
    setLogReporter(null)
    setLogTranslator((key) => zh[key])
  })
  assert.deepEqual(Object.keys(zh).sort(), Object.keys(en).sort())
  const log = createLogger('[Test]')
  for (const language of [zh, en, zh]) {
    setLogTranslator((key) => language[key])
    log.error('mailTestRecordUnconfirmed', new Error('不应上报'))
    assert.equal(errors.mock.calls.at(-1).arguments[1], language.mailTestRecordUnconfirmed)
    assert.deepEqual(reports.at(-1), {
      level: 'error',
      args: ['[Test]', en.mailTestRecordUnconfirmed]
    })
    log.warn('routeWarning', '本地化的路由说明', { message: '不应上报' })
    assert.deepEqual(reports.at(-1), { level: 'warn', args: ['[Test]', en.routeWarning] })
  }
})
