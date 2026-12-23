import assert from 'node:assert/strict'
import { test } from 'node:test'
import { themePresets, themeSwatch } from '../../../config/modules/themeColors.ts'
import { setElementThemeColor, themeAccent } from '../colors.ts'

test('the lower-left and upper-right swatch colors match the two applied accents', () => {
  for (const key of Object.keys(themePresets)) {
    const day = themeAccent(key, false)
    const night = themeAccent(key, true)
    assert.notEqual(day, night)
    assert.equal(themeSwatch(key), `linear-gradient(to top right, ${day} 50%, ${night} 50%)`)
  }
})

function captureThemeTokens(t) {
  const tokens = new Map()
  globalThis.document = { documentElement: { style: { setProperty: (k, v) => tokens.set(k, v) } } }
  t.after(() => delete globalThis.document)
  return tokens
}

test('solid accents use white text in light mode across presets and custom colors', (t) => {
  const tokens = captureThemeTokens(t)
  for (const seed of [...Object.keys(themePresets), '#197392', '#FFFFFF', '#000000']) {
    setElementThemeColor(seed, true)
    assert.equal(
      tokens.get('--freesia-on-primary'),
      seed === '#9984E3' ? '#201932' : '#000000',
      seed
    )
    setElementThemeColor(seed, false)
    assert.equal(tokens.get('--freesia-on-primary'), '#FFFFFF', seed)
    assert.equal(tokens.get('--el-color-primary'), themeAccent(seed, false), seed)
  }
})

test('switching modes resolves the entire violet palette, including both legacy brand presets', (t) => {
  const tokens = captureThemeTokens(t)
  const seed = Object.keys(themePresets)[0]
  assert.equal(seed, '#9984E3')
  for (const key of [seed, '#7656D6', '#e1d9fc']) {
    setElementThemeColor(key, true)
    assert.equal(tokens.get('--el-color-primary'), '#B9A5F5')
    assert.equal(tokens.get('--el-color-primary-dark-2'), '#A38AE8')
    assert.equal(tokens.get('--el-color-primary-light-9'), '#302942')
    assert.equal(tokens.get('--freesia-on-primary'), '#201932')
    setElementThemeColor(key, false)
    assert.equal(tokens.get('--el-color-primary'), '#9984E3')
    assert.equal(tokens.get('--el-color-primary-dark-2'), '#816FBF')
    assert.equal(tokens.get('--el-color-primary-light-9'), '#F7F5FE')
    assert.equal(tokens.get('--freesia-on-primary'), '#FFFFFF')
  }
  setElementThemeColor('#5D87FF', false)
  assert.equal(tokens.get('--el-color-primary'), '#5D87FF')
  assert.notEqual(tokens.get('--el-color-primary-light-9'), '#F7F5FE')
})

test('custom colors adapt only where needed, even at the extremes', () => {
  assert.equal(themeAccent('#197392', false), '#197392')
  assert.notEqual(themeAccent('#197392', true), '#197392')
  assert.notEqual(themeAccent('#fff', false), '#fff')
  assert.notEqual(themeAccent('#000', true), '#000')
  assert.equal(themeAccent('#FFFFFF', true), '#FFFFFF')
  assert.equal(themeAccent('#000000', false), '#000000')
})
