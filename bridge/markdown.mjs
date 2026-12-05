/**
 * Markdown → HTML for phone file preview (dark theme, relative images stay relative).
 */

function escapeHtml(s) {
  return String(s)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function inline(src) {
  let s = escapeHtml(src)
  s = s.replace(/!\[([^\]]*)\]\(([^)]+)\)/g, '<img src="$2" alt="$1">')
  s = s.replace(/\[([^\]]+)\]\(([^)]+)\)/g, '<a href="$2">$1</a>')
  s = s.replace(/`([^`]+)`/g, '<code>$1</code>')
  s = s.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
  s = s.replace(/__([^_]+)__/g, '<strong>$1</strong>')
  s = s.replace(/\*([^*]+)\*/g, '<em>$1</em>')
  return s
}

function splitTableRow(line) {
  return line
    .trim()
    .replace(/^\|/, '')
    .replace(/\|$/, '')
    .split('|')
    .map((c) => c.trim())
}

function isTableRow(line) {
  const t = line.trim()
  return t.startsWith('|') && t.endsWith('|') && (t.match(/\|/g) || []).length >= 2
}

function isTableSep(line) {
  if (!isTableRow(line)) return false
  return /^[\s|:\-]+$/.test(line.trim())
}

export function mdToHtml(src) {
  const lines = String(src || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n')
  const out = []
  let i = 0
  while (i < lines.length) {
    const trimmed = lines[i].trim()
    if (!trimmed) {
      i += 1
      continue
    }
    if (trimmed.startsWith('```')) {
      const lang = escapeHtml(trimmed.slice(3).trim())
      const buf = []
      i += 1
      while (i < lines.length && !lines[i].trim().startsWith('```')) {
        buf.push(lines[i])
        i += 1
      }
      if (i < lines.length) i += 1
      out.push(`<pre><code class="lang-${lang}">${escapeHtml(buf.join('\n'))}</code></pre>`)
      continue
    }
    if (trimmed === '---' || trimmed === '***' || trimmed === '___') {
      out.push('<hr>')
      i += 1
      continue
    }
    const h = /^(#{1,6})\s+(.*)$/.exec(trimmed)
    if (h) {
      const n = h[1].length
      out.push(`<h${n}>${inline(h[2])}</h${n}>`)
      i += 1
      continue
    }
    if (trimmed.startsWith('>')) {
      const parts = []
      while (i < lines.length && lines[i].trim().startsWith('>')) {
        parts.push(lines[i].trim().replace(/^>\s?/, ''))
        i += 1
      }
      out.push(`<blockquote>${inline(parts.join(' '))}</blockquote>`)
      continue
    }
    if (isTableRow(trimmed) && i + 1 < lines.length && isTableSep(lines[i + 1])) {
      const headers = splitTableRow(trimmed)
      i += 2
      const rows = []
      while (i < lines.length && isTableRow(lines[i].trim())) {
        rows.push(splitTableRow(lines[i].trim()))
        i += 1
      }
      let html = '<table><thead><tr>'
      html += headers.map((c) => `<th>${inline(c)}</th>`).join('')
      html += '</tr></thead><tbody>'
      for (const row of rows) {
        html += '<tr>' + row.map((c) => `<td>${inline(c)}</td>`).join('') + '</tr>'
      }
      html += '</tbody></table>'
      out.push(html)
      continue
    }
    const ul = /^[-*+]\s+(.*)$/.exec(trimmed)
    if (ul) {
      const items = []
      while (i < lines.length) {
        const m = /^[-*+]\s+(.*)$/.exec(lines[i].trim())
        if (!m) break
        items.push(`<li>${inline(m[1])}</li>`)
        i += 1
      }
      out.push(`<ul>${items.join('')}</ul>`)
      continue
    }
    const ol = /^\d+[.)]\s+(.*)$/.exec(trimmed)
    if (ol) {
      const items = []
      while (i < lines.length) {
        const m = /^\d+[.)]\s+(.*)$/.exec(lines[i].trim())
        if (!m) break
        items.push(`<li>${inline(m[1])}</li>`)
        i += 1
      }
      out.push(`<ol>${items.join('')}</ol>`)
      continue
    }
    const para = [trimmed]
    i += 1
    while (i < lines.length) {
      const n = lines[i].trim()
      if (!n) break
      if (
        n.startsWith('```') ||
        n.startsWith('#') ||
        n === '---' ||
        n.startsWith('>') ||
        /^[-*+]\s+/.test(n) ||
        /^\d+[.)]\s+/.test(n) ||
        isTableRow(n)
      ) {
        break
      }
      para.push(n)
      i += 1
    }
    out.push(`<p>${inline(para.join(' '))}</p>`)
  }
  return out.join('\n')
}

export function wrapMdPage(bodyHtml, title) {
  const t = escapeHtml(title || 'Markdown')
  return `<!DOCTYPE html>
<html lang="en"><head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${t}</title>
<style>
:root { --bg:#11140f; --fg:#ece7d8; --muted:#9a937f; --card:#1b1f18; --acc:#c4a35a; --line:#2c3228; }
html,body { margin:0; background:var(--bg); color:var(--fg); font:16px/1.5 "Segoe UI", system-ui, sans-serif; }
main { max-width:820px; margin:0 auto; padding:1.2rem 1.1rem 3rem; }
h1,h2,h3,h4 { color:#f5f0ea; border-bottom:1px solid var(--line); padding-bottom:.25rem; }
a { color:#d7c48a; }
code { background:#161910; padding:.1rem .35rem; border-radius:4px; font-size:.9em; }
pre { background:#161910; border:1px solid var(--line); padding:.8rem; overflow:auto; border-radius:8px; }
pre code { padding:0; background:none; }
blockquote { margin:.6rem 0; padding:.4rem .8rem; border-left:3px solid var(--acc); color:var(--muted); }
table { border-collapse:collapse; width:100%; margin:.8rem 0; font-size:.92rem; }
th,td { border:1px solid #3a4134; padding:.35rem .5rem; vertical-align:top; }
th { background:#242a20; }
img { max-width:100%; height:auto; border:1px solid var(--line); border-radius:6px; }
hr { border:0; border-top:1px solid var(--line); }
ul,ol { padding-left:1.3rem; }
</style>
</head><body><main>
${bodyHtml}
</main></body></html>`
}

/** Plain .txt in the same dark page as Markdown. Markup in the file stays text. */
export function wrapPlainPage(src, title) {
  const text = String(src || '').replace(/\r\n/g, '\n').replace(/\r/g, '\n')
  const body = `<pre style="white-space:pre-wrap;overflow-wrap:anywhere;background:transparent;border:0;padding:0;margin:0">${escapeHtml(text)}</pre>`
  return wrapMdPage(body, title || 'Text')
}
