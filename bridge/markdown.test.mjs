import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mdToHtml, wrapMdPage, wrapPlainPage } from './markdown.mjs'

test('md headings lists code table', () => {
  const html = mdToHtml(`# Title
Hello **world** and \`x\`.

- a
- b

| h1 | h2 |
| --- | --- |
| 1 | 2 |

\`\`\`js
ok()
\`\`\`
`)
  assert.match(html, /<h1>Title<\/h1>/)
  assert.match(html, /<strong>world<\/strong>/)
  assert.match(html, /<code>x<\/code>/)
  assert.match(html, /<li>/)
  assert.match(html, /<th>/)
  assert.match(html, /ok\(\)/)
  assert.match(wrapMdPage(html, 'Doc'), /<title>Doc<\/title>/)
})

test('relative image stays relative', () => {
  const html = mdToHtml('![board](../../../data/foo.jpg)')
  assert.match(html, /src="\.\.\/\.\.\/\.\.\/data\/foo\.jpg"/)
})

test('plain text escapes markup and keeps breaks', () => {
  const html = wrapPlainPage('Hello <script>x</script>\nline', 'Note.txt')
  assert.match(html, /<title>Note.txt<\/title>/)
  assert.match(html, /Hello &lt;script&gt;x&lt;\/script&gt;/)
  assert.match(html, /white-space:pre-wrap/)
  assert.equal(/<script>/i.test(html), false)
})
