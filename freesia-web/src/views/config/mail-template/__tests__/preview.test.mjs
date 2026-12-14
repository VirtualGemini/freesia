import assert from 'node:assert/strict'
import { test } from 'node:test'
import { createRequire } from 'node:module'
import { previewDocument } from '../template-content.ts'

// A test-only DOM can be supplied offline; the application has no DOM emulator dependency.
const { JSDOM, ResourceLoader } = createRequire(import.meta.url)(
  process.env.MAIL_TEMPLATE_JSDOM || 'jsdom'
)
const requests = []
class OfflineResources extends ResourceLoader {
  fetch(url) {
    requests.push(url)
    return null
  }
}
const dom = new JSDOM('', { url: 'https://app.invalid/', resources: new OfflineResources() })
globalThis.document = dom.window.document
globalThis.DOMParser = dom.window.DOMParser

test('preview keeps linked image geometry and text but has no template destinations', () => {
  const content =
    '<p><a href="/details" target="_blank"><img src="/logo" width="239" height="67" alt="Logo"></a>Welcome</p>'
  const output = new JSDOM(previewDocument(content), {
    url: 'https://app.invalid/',
    resources: new OfflineResources()
  }).window.document
  assert.match(output.body.textContent, /Welcome/)
  assert.ok(output.querySelector('[role="img"], img'))
  assert.match(output.body.innerHTML, /239/)
  assert.match(output.body.innerHTML, /67/)
  assert.doesNotMatch(output.body.innerHTML, /\/logo|\/details|href=|target=|download=|srcset=/i)
  assert.match(
    output.querySelector('meta[http-equiv="Content-Security-Policy"]').content,
    /default-src 'none'/
  )
  assert.deepEqual(requests, [])
})

test('a notice accepts static links and escaped code, while code templates require both tokens in visible body text', async () => {
  const { validateTemplate } = await import('../template-content.ts')
  const input = {
    sendType: 'EMAIL_CHANGED_NOTICE',
    language: 'zh',
    subject: '{{ appName }}',
    content:
      '<p>Hello {{username}}</p><a href="mailto:admin@example.invalid?subject=help">Help</a><code>&lt;script&gt;</code>'
  }
  assert.doesNotThrow(() => validateTemplate(input))
  for (const content of [
    '<a href="/">{{code}}</a>{{validityMinutes}}',
    '{{code}}<span hidden>{{validityMinutes}}</span>',
    '{{code}}<span style="display:none">{{validityMinutes}}</span>'
  ]) {
    assert.throws(() => validateTemplate({ ...input, sendType: 'LOGIN_CODE', content }), {
      message: 'codeBody'
    })
  }
  assert.doesNotThrow(() =>
    validateTemplate({
      ...input,
      sendType: 'LOGIN_CODE',
      content: '{{code}}: {{ validityMinutes }}'
    })
  )
  for (const subject of ['a\nb', 'a\tb', '\u2028b'])
    assert.throws(() => validateTemplate({ ...input, subject }), { message: 'subjectControl' })
  for (const [field, value, message] of [
    ['subject', '  ', 'subject'],
    ['subject', 'a'.repeat(501), 'subjectSize'],
    ['content', 'a'.repeat(512 * 1024 + 1), 'bodySize'],
    ['content', '<p>  </p>', 'body'],
    ['content', '<p style="color:red;color:blue">x</p>', 'duplicateStyle'],
    ['content', '<div>'.repeat(130) + 'text' + '</div>'.repeat(130), 'depth']
  ])
    assert.throws(() => validateTemplate({ ...input, [field]: value }), { message })
  for (const content of [
    '{{code}}',
    '{{ username.name }}',
    '{{{username}}}',
    '{{\tusername}}',
    '{{username',
    '<p title="{{username}}">Hi</p>',
    '<!--{{username}}-->Hi'
  ]) {
    assert.throws(() => validateTemplate({ ...input, content }), { message: 'variables' })
  }
})

test('the block editor keeps authored image sources, even nested links, while using only passive content for display', async () => {
  const { parseHtmlToBlocks, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const { passiveFragment } = await import('../template-content.ts')
  const content =
    '<div><p>Before <a href="/open"><img src="cid:diagram" width="72" height="56" alt="diagram"></a> after</p><img src="/chart" width="21" height="45"></div>'
  const blocks = parseHtmlToBlocks(content)
  const saved = serializeBlocksToHtml(blocks)
  assert.match(saved, /cid:diagram/)
  assert.match(saved, /src="\/chart"/)
  assert.doesNotMatch(saved, /role="img"/)
  assert.match(saved, /href="\/open"/)
  const display = passiveFragment(saved)
  assert.doesNotMatch(display, /cid:diagram|\/chart|\/open/)
  assert.match(display, /56px/)
  assert.match(display, /45px/)
})

test('Markdown keeps static destinations intact, rejects active markup and substitutes samples as text only', async () => {
  const { renderMarkdown } = await import('../editor-constants.ts')
  const { passiveFragment, sampleText, validateTemplate } = await import('../template-content.ts')
  const html = renderMarkdown('[Read](/a_b_c) {{username}}')
  assert.match(html, /href="\/a_b_c"/)
  const text = '**Example** {{appName}} <b>literal</b>'
  const display = new JSDOM(
    passiveFragment(html, (s) => sampleText(s, 'EMAIL_CHANGED_NOTICE', { username: text }))
  ).window.document
  assert.equal(display.querySelector('b,a,img,strong'), null)
  assert.match(display.body.textContent, /\*\*Example\*\* \{\{appName\}\} <b>literal<\/b>/)
  const check = (content) =>
    validateTemplate({
      language: 'en',
      sendType: 'PASSWORD_CHANGED_NOTICE',
      subject: 'Notice',
      content: renderMarkdown(content)
    })
  assert.throws(() => check('Unexpected <form>input</form>'), { message: 'markup' })
  assert.doesNotThrow(() => check('Example: `<form>`'))
})

test('no author URL, style, event or navigation attribute is ever handed to the parent HTML parser', async () => {
  const { readMailHtml, previewDocument } = await import('../template-content.ts')
  const native = globalThis.DOMParser
  const seen = []
  globalThis.DOMParser = class extends native {
    parseFromString(s, type) {
      seen.push(s)
      return super.parseFromString(s, type)
    }
  }
  try {
    const html =
      '<a href="/local-reference" download target="_blank"><img src="https://example.invalid/remote-reference" width="80" height="24"></a><p style="font-family:RemoteReference,serif">Caption</p>'
    readMailHtml(html)
    const output = previewDocument(html)
    assert.ok(seen.length >= 2)
    for (const payload of seen)
      assert.doesNotMatch(
        payload,
        /local-reference|remote-reference|href=|src=|style=|target=|download|RemoteReference/i
      )
    assert.doesNotMatch(output, /local-reference|remote-reference|RemoteReference/i)
    const before = seen.length
    for (const content of [
      '<form></form>',
      '<iframe></iframe>',
      '<meta http-equiv="refresh" content="0">',
      '<p onclick="">caption</p>',
      '<style>p{color:red}</style>',
      '<link rel="stylesheet" href="/local.css">',
      '<p style="background:url(/local-image)">caption</p>'
    ])
      assert.throws(() => previewDocument(content))
    assert.equal(seen.length, before)
    assert.deepEqual(requests, [])
  } finally {
    globalThis.DOMParser = native
  }
})

test('moving blocks and editing text keeps the original document, body and each enclosing width/style', async () => {
  const { parseHtmlToBlocks, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const before =
    '<!DOCTYPE html><html lang="zh"><head><title>主题</title></head><body style="background:#ddd"><main style="width:83%;margin:4px auto"><section style="padding:13px;max-width:740px">'
  const after = '</section></main></body></html>'
  const source = before + '<h2>First</h2><p>Second</p>' + after
  const blocks = parseHtmlToBlocks(source)
  blocks.reverse()
  blocks[0].props.content = 'Revised'
  const html = serializeBlocksToHtml(blocks, 'zh', source)
  assert.ok(html.startsWith(before))
  assert.ok(html.endsWith(after))
  assert.doesNotMatch(html, /600px/)
  assert.ok(html.indexOf('Revised') < html.indexOf('First'))
})

test('an authored width and its styles on a text-only outer element survive a text edit; ambiguous layouts stay source-only', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source = '<div style="width:420px;background:#eee">Original</div>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.content = 'New'
  const html = serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)
  assert.match(html, /^<div style="width:420px;background:#eee">/)
  assert.match(html, /New/)
  const unrepresentable = '<ul><li>one<li>two</ul>'
  const other = readBlockLayout(unrepresentable)
  assert.ok(other.layout.locked)
  assert.throws(() => serializeBlocksToHtml(other.blocks, 'en', other.layout), {
    message: 'layout'
  })
})

test('editing a block keeps its authored tag, typography, spacing and enclosing styles', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source =
    '<main style="width:73%"><h2 style="font-size:32px;margin:3px">Title</h2><p style="padding:7px;line-height:31px;font-family:Georgia;color:#123456" dir="rtl">Original</p></main>'
  const parsed = readBlockLayout(source)
  parsed.blocks[1].props.content = 'Revised\nsecond line'
  const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
    .document
  const paragraph = output.querySelector('p')
  assert.equal(paragraph.textContent, 'Revisedsecond line')
  assert.ok(paragraph.querySelector('br'))
  assert.equal(paragraph.getAttribute('dir'), 'rtl')
  assert.equal(paragraph.style.padding, '7px')
  assert.equal(paragraph.style.lineHeight, '31px')
  assert.equal(paragraph.style.fontFamily, 'Georgia')
  assert.equal(paragraph.style.color, 'rgb(18, 52, 86)')
  assert.equal(output.querySelector('h2').style.fontSize, '32px')
  assert.equal(output.querySelector('main').style.width, '73%')
})

test('changing a block property updates only that property and preserves the other authored styles', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source =
    '<main><p style="padding:7px;line-height:31px;font-family:Georgia;color:#123456" dir="rtl">Original</p><img src="/old-image" style="border-radius:9px;width:81px;height:43px" alt="Before"></main>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.color = '#abcdef'
  parsed.blocks[1].props.src = '/new-image'
  const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
    .document
  assert.equal(output.querySelector('p').style.color, 'rgb(171, 205, 239)')
  assert.equal(output.querySelector('p').style.padding, '7px')
  assert.equal(output.querySelector('p').getAttribute('dir'), 'rtl')
  assert.equal(output.querySelector('img').getAttribute('src'), '/new-image')
  assert.equal(output.querySelector('img').style.borderRadius, '9px')
  assert.equal(output.querySelector('img').style.width, '81px')
})

test('editing a table cell retains the table and cell layout instead of rebuilding a default section', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source =
    '<table style="width:72%;border:3px solid red"><tr><td style="padding:7px;line-height:31px" width="70%">Original</td></tr></table>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.content = 'Revised'
  const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
    .document
  assert.equal(output.querySelector('table').style.width, '72%')
  assert.equal(output.querySelector('table').style.border, '3px solid red')
  assert.equal(output.querySelector('td').style.lineHeight, '31px')
  assert.equal(output.querySelector('td').getAttribute('width'), '70%')
  assert.equal(output.querySelector('td').textContent, 'Revised')
})

test('editing an existing border color keeps its shorthand without creating duplicate declarations', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const { validateTemplate } = await import('../template-content.ts')
  const source = '<hr style="border-color:red;border:3px solid red;margin:7px"><p>Body</p>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.color = '#abcdef'
  const content = serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)
  assert.doesNotThrow(() =>
    validateTemplate({
      sendType: 'EMAIL_CHANGED_NOTICE',
      language: 'en',
      subject: 'Notice',
      content
    })
  )
  const divider = new JSDOM(content).window.document.querySelector('hr')
  assert.equal(divider.style.borderWidth, '3px')
  assert.equal(divider.style.borderColor, 'rgb(171, 205, 239)')
  assert.equal(divider.style.margin, '7px')
})

test('moving a block preserves adjacent authored text runs without inserting paragraph styles', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source = '<main>Prefix <p>Middle</p> Suffix</main>'
  const parsed = readBlockLayout(source)
  parsed.blocks.reverse()
  const content = serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)
  assert.equal(content, '<main> Suffix<p>Middle</p>Prefix </main>')
})

test('editing an ordered list retains its start number, container and item presentation', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source =
    '<ol start="5" style="padding:7px"><li style="margin:3px;color:#123456" dir="rtl">Alpha</li><li style="padding:9px">Beta</li></ol>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.content = parsed.blocks[0].props.content.replace('Alpha', 'Revised')
  const content = serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)
  const output = new JSDOM(content).window.document
  assert.equal(output.querySelector('ol').getAttribute('start'), '5')
  assert.equal(output.querySelector('ol').style.padding, '7px')
  assert.equal(output.querySelector('li').style.margin, '3px')
  assert.equal(output.querySelector('li').getAttribute('dir'), 'rtl')
  assert.equal(output.querySelector('li').textContent, 'Revised')
  assert.equal(output.querySelectorAll('li')[1].style.padding, '9px')
  assert.equal(output.querySelector('ul'), null)
})

test('editing reversed list text retains descending numbering in the input and saved list', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source = '<ol start="8" reversed><li>Alpha</li><li>Beta</li></ol>'
  const parsed = readBlockLayout(source)
  assert.equal(parsed.blocks[0].props.content, '8. Alpha\n7. Beta')
  parsed.blocks[0].props.content = '8. Revised\n7. Beta'
  const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
    .document
  assert.equal(output.querySelector('ol').getAttribute('start'), '8')
  assert.equal(output.querySelector('ol').hasAttribute('reversed'), true)
  assert.equal(output.querySelector('li').textContent, 'Revised')
})

test('editing nested list text preserves ordered and unordered nesting and every item style', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source =
    '<ol start="5" style="padding:7px"><li style="margin:3px">Outer<ul style="padding:11px"><li style="color:#123456">Inner</li></ul></li><li>Last</li></ol>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.content = parsed.blocks[0].props.content.replace('Inner', 'Revised')
  const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
    .document
  assert.equal(output.querySelector('ol').getAttribute('start'), '5')
  assert.equal(output.querySelectorAll('ol > li').length, 2)
  const nested = output.querySelector('ol > li > ul')
  assert.ok(nested)
  assert.equal(nested.style.padding, '11px')
  assert.equal(nested.querySelector('li').style.color, 'rgb(18, 52, 86)')
  assert.equal(nested.querySelector('li').textContent, 'Revised')
})

test('list structure changes are rejected instead of silently renumbering or dropping item styles', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source = '<ol start="5"><li style="margin:7px">Alpha</li><li>Beta</li></ol>'
  for (const change of [
    '- Alpha\n- Beta',
    '1. Alpha\n2. Beta',
    '5. Alpha',
    '5. Alpha\n6. Beta\n7. New'
  ]) {
    const parsed = readBlockLayout(source)
    parsed.blocks[0].props.content = change
    assert.throws(() => serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout), {
      message: 'layout'
    })
    assert.equal(parsed.blocks[0].props.content, change)
  }
})

test('unordered list edits preserve list and item styles, while literal formatting stays in source', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source = '<ul style="padding:7px"><li style="margin:3px">Alpha</li></ul>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.content = '- Revised'
  assert.equal(
    serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout),
    source.replace('Alpha', 'Revised')
  )
  const literal = '<ol start="5"><li style="margin:3px">**literal**</li></ol>'
  const rich = readBlockLayout(literal)
  assert.equal(rich.blocks[0].type, 'source')
  rich.blocks[0].props.content = rich.blocks[0].props.content.replace('literal', 'revised')
  const output = new JSDOM(serializeBlocksToHtml(rich.blocks, 'en', rich.layout)).window.document
  assert.equal(output.querySelector('li').textContent, '**revised**')
  assert.equal(output.querySelector('strong'), null)
})

test('editing list text keeps visible leading and trailing spaces', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  const source = '<ol start="5"><li style="white-space:pre">  Alpha  </li></ol>'
  const parsed = readBlockLayout(source)
  parsed.blocks[0].props.content = parsed.blocks[0].props.content.replace('Alpha', 'Revised')
  const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
    .document
  assert.equal(output.querySelector('li').textContent, '  Revised  ')
  assert.equal(output.querySelector('li').style.whiteSpace, 'pre')
  assert.equal(output.querySelector('ol').getAttribute('start'), '5')
})

test('editing authored text outside lists preserves significant whitespace and nonbreaking spaces', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  for (const source of [
    '<p style="white-space:pre">  Alpha  </p>',
    '<h2 style="white-space:pre">  Alpha  </h2>',
    '<p style="white-space:pre"><span>Alpha</span>  </p>',
    '<a href="/help" style="white-space:pre;background-color:#123456">  Alpha  </a>',
    '<p>Alpha&nbsp;Beta</p>',
    '<div style="white-space:pre">  Alpha  </div>',
    '<table><tr><td style="white-space:pre">  Alpha  </td><td>Beta</td></tr></table>',
    ' Alpha <p>Beta</p>'
  ]) {
    const parsed = readBlockLayout(source)
    assert.ok(parsed.blocks.every((block) => block.props.content?.trim()))
    const block = parsed.blocks.find((item) => item.props.content?.includes('Alpha'))
    assert.ok(block)
    block.props.content = block.props.content.replace('Alpha', 'Revised')
    const actual = serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)
    const expected = source.replace('Alpha', 'Revised')
    assert.equal(
      new JSDOM(actual).window.document.body.textContent,
      new JSDOM(expected).window.document.body.textContent
    )
    assert.equal(
      new JSDOM(actual).window.document.body.innerHTML,
      new JSDOM(expected).window.document.body.innerHTML
    )
  }
})

test('editing adjacent inline elements retains whitespace between and around the elements', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  for (const source of [
    '<span>Alpha</span> <span>Beta</span>',
    '  <span>Alpha</span>  <span>Beta</span>  ',
    '<main style="white-space:pre"><span>Alpha</span>\n\t<span>Beta</span></main>'
  ]) {
    const parsed = readBlockLayout(source)
    assert.ok(parsed.blocks.every((block) => block.props.content?.trim()))
    const block = parsed.blocks.find((item) => item.props.content?.includes('Alpha'))
    assert.ok(block)
    block.props.content = block.props.content.replace('Alpha', 'Revised')
    assert.equal(
      serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout),
      source.replace('Alpha', 'Revised')
    )
  }
})

test('authored list whitespace survives text edits in ordered and unordered lists', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  for (const [authored, expected] of [
    [' Alpha', ' Revised'],
    ['Alpha ', 'Revised '],
    ['Alpha  Beta', 'Revised  Beta'],
    ['Alpha\tBeta', 'Revised\tBeta'],
    ['Alpha&nbsp;Beta', 'Revised\u00a0Beta'],
    ['&nbsp;Alpha&nbsp;', '\u00a0Revised\u00a0']
  ]) {
    for (const [open, close] of [
      ['<ol start="8" reversed style="padding:7px">', '</ol>'],
      ['<ul style="padding:7px">', '</ul>']
    ]) {
      const parsed = readBlockLayout(
        `${open}<li style="white-space:pre;margin:3px" dir="rtl">${authored}</li>${close}`
      )
      parsed.blocks[0].props.content = parsed.blocks[0].props.content.replace('Alpha', 'Revised')
      const output = new JSDOM(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout)).window
        .document
      const list = output.querySelector('ol,ul')
      const item = list.querySelector('li')
      assert.equal(item.textContent, expected, authored)
      assert.equal(item.style.whiteSpace, 'pre')
      assert.equal(item.style.margin, '3px')
      assert.equal(item.getAttribute('dir'), 'rtl')
      assert.equal(list.style.padding, '7px')
      if (list.localName === 'ol') {
        assert.equal(list.getAttribute('start'), '8')
        assert.equal(list.hasAttribute('reversed'), true)
      }
    }
  }
})

test('new whitespace in list property input is rejected without changing the input or original', async () => {
  const { readBlockLayout, serializeBlocksToHtml } = await import('../editor-constants.ts')
  for (const [source, marker] of [
    ['<ol start="5"><li style="white-space:pre">Alpha</li></ol>', '5.'],
    ['<ul><li style="white-space:pre">Alpha</li></ul>', '-']
  ]) {
    for (const body of [
      ' Revised',
      'Revised ',
      'Revised  Beta',
      'Revised\tBeta',
      'Revised\u00a0Beta',
      '\u00a0Revised\u00a0'
    ]) {
      const parsed = readBlockLayout(source)
      const content = `${marker} ${body}`
      parsed.blocks[0].props.content = content
      assert.throws(() => serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout), {
        message: 'layout'
      })
      assert.equal(parsed.blocks[0].props.content, content)
      parsed.blocks[0].props.content = `${marker} Alpha`
      assert.equal(serializeBlocksToHtml(parsed.blocks, 'en', parsed.layout), source)
    }
  }
})
