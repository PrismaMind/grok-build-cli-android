/**
 * Compact ACP updates.jsonl into phone-sized chat items.
 */
import { MISSING_USAGE, footerFromUpdate, stampClock } from './footer.mjs'

/** Instant the event was written. Milliseconds stay in the value; the phone shows seconds. */
export function eventInstant(row) {
  const meta = row?.params?._meta || row?._meta
  const ms = Number(meta?.agentTimestampMs)
  if (Number.isFinite(ms) && ms > 0) return new Date(ms).toISOString()
  const sec = Number(row?.timestamp)
  if (Number.isFinite(sec) && sec > 1_000_000_000) return new Date(sec * 1000).toISOString()
  return ''
}

export function coalesceHistory(lines, { maxItems = 80, maxText = 8000, pin = true } = {}) {
  const items = []
  const tools = new Map()

  const pushText = (kind, text, at) => {
    const cap = kind === 'thought' ? 4000 : maxText
    const last = items[items.length - 1]
    if (last && last.kind === kind && kind !== 'tool') {
      last.text = (last.text + text).slice(0, cap)
      if (!last.at && at) last.at = at
      return
    }
    items.push({ kind, text: String(text || '').slice(0, cap), at: at || '' })
  }

  for (const raw of lines) {
    if (!raw || !String(raw).trim()) continue
    let row
    try {
      row = typeof raw === 'string' ? JSON.parse(raw) : raw
    } catch {
      continue
    }
    const update = row?.params?.update || row?.update || row
    const type = update?.sessionUpdate
    if (!type) continue
    const at = eventInstant(row)

    if (type === 'user_message_chunk') {
      pushText('user', chunkText(update), at)
    } else if (type === 'agent_message_chunk') {
      pushText('assistant', chunkText(update), at)
    } else if (type === 'agent_thought_chunk') {
      pushText('thought', chunkText(update), at)
    } else if (type === 'tool_call') {
      const id = update.toolCallId || `t${tools.size}`
      const item = {
        kind: 'tool',
        toolCallId: id,
        title: update.title || update._meta?.['x.ai/tool']?.name || 'tool',
        status: update.status || 'pending',
        input: summarize(update.rawInput, 400),
        output: '',
        at,
      }
      tools.set(id, item)
      items.push(item)
    } else if (type === 'tool_call_update') {
      const id = update.toolCallId
      const item = tools.get(id)
      if (!item) continue
      if (update.title) item.title = update.title
      if (update.status) item.status = update.status
      if (update.rawInput) item.input = summarize(update.rawInput, 400)
      const out = extractToolText(update)
      if (out) item.output = out.slice(0, 1200)
    } else if (type === 'auto_compact_started') {
      const pct = Number(update.percentage)
      items.push({
        kind: 'system',
        text: pct > 0 ? `Compacting context (${pct}%)` : 'Compacting context',
        at,
      })
    } else if (type === 'auto_compact_completed') {
      const before = tokenLabel(update.tokens_before)
      const after = tokenLabel(update.tokens_after)
      items.push({
        kind: 'system',
        text: before && after ? `Context compacted (${before} → ${after})` : 'Context compacted',
        at,
      })
    } else if (type === 'turn_completed') {
      const footer = footerFromUpdate(update)
      const target = assistantAfterLastUser(items)
      if (target && footer && (!target.footer || footer !== MISSING_USAGE)) target.footer = footer
    } else if (type === 'plan') {
      // The plan card reads latestPlanEntries. A chat row would stay open at the end of the turn.
    } else if (type === 'available_commands') {
      items.push({
        kind: 'commands',
        commands: (update.commands || []).map((c) => c.name || c).filter(Boolean),
      })
    }
  }

  const filtered = items.filter((it) => {
    if (it.kind === 'commands') return false
    if (it.kind === 'assistant' && !it.text?.trim()) return false
    if (it.kind === 'user' && !it.text?.trim()) return false
    if (it.kind === 'thought' && !it.text?.trim()) return false
    if (it.kind === 'system' && !it.text?.trim()) return false
    return true
  })
  for (const it of filtered) {
    if (it.kind === 'assistant' && !String(it.footer || '').trim()) it.footer = MISSING_USAGE
  }
  if (!pin) return filtered
  return pinLastAssistant(filtered, maxItems)
}

/** Stamp clocks on the full coalesce list, then keep the phone tail. */
export function historyWithClocks(lines, clocks, opts = {}) {
  const items = coalesceHistory(lines, { maxText: 16000, ...opts, pin: false })
  stampClock(items, clocks)
  return pinLastAssistant(items, opts.maxItems ?? 80)
}

function assistantAfterLastUser(items) {
  let lastUser = -1
  for (let i = 0; i < items.length; i++) {
    if (items[i].kind === 'user') lastUser = i
  }
  let target = null
  for (let i = lastUser + 1; i < items.length; i++) {
    if (items[i].kind === 'assistant') target = items[i]
  }
  return target
}

function tokenLabel(value) {
  const n = Number(value)
  if (!Number.isFinite(n) || n <= 0) return ''
  if (n >= 1000) return `${Math.round(n / 1000)}k`
  return String(n)
}

function chunkText(update) {
  const c = update?.content
  if (typeof c?.text === 'string' && c.text) return c.text
  if (Array.isArray(c)) {
    return c.map((x) => x?.content?.text || x?.text || '').join('')
  }
  return ''
}

function userText(item) {
  return item?.kind === 'user' && item.text?.trim() ? item : null
}

export function pinLastAssistant(filtered, maxItems) {
  if (maxItems < 1) return []
  const tail = filtered.slice(-maxItems)
  const lastA = [...filtered].reverse().find((it) => it.kind === 'assistant' && it.text?.trim())
  let kept = tail
  if (lastA && !kept.includes(lastA)) {
    const without = kept.filter((it) => it !== lastA)
    kept = [...without.slice(-(Math.max(maxItems - 1, 0))), lastA]
  }
  const needed = []
  const lastUser = userText([...filtered].reverse().find((it) => userText(it)))
  if (lastUser && !kept.includes(lastUser)) needed.push(lastUser)
  const tailStart = Math.max(filtered.length - tail.length, 0)
  for (let i = tailStart - 1; i >= 0; i--) {
    const opener = userText(filtered[i])
    if (!opener) continue
    if (!kept.includes(opener) && !needed.includes(opener)) needed.push(opener)
    break
  }
  if (needed.length === 0 || maxItems < 2) return kept
  needed.sort((a, b) => filtered.indexOf(a) - filtered.indexOf(b))
  const room = Math.max(maxItems - needed.length, 1)
  let body = kept.filter((it) => !needed.includes(it)).slice(-room)
  if (lastA && !needed.includes(lastA) && !body.includes(lastA)) {
    body = [...body.filter((it) => it !== lastA).slice(-(Math.max(room - 1, 0))), lastA]
  }
  return [...needed, ...body].slice(-maxItems)
}

function extractToolText(update) {
  if (typeof update.rawOutput === 'string') return update.rawOutput
  const content = update.content
  if (Array.isArray(content)) {
    const bits = []
    for (const c of content) {
      const t = c?.content?.text || c?.text
      if (t) bits.push(t)
    }
    if (bits.length) return bits.join('\n')
  }
  if (update.rawOutput && typeof update.rawOutput === 'object') {
    const r = update.rawOutput
    if (r.FileContent?.content_concise) return r.FileContent.content_concise
    if (r.Content?.content) return String(r.Content.content).slice(0, 1200)
    if (r.TodosUpdated?.summary_for_prompt) return r.TodosUpdated.summary_for_prompt
    try {
      return JSON.stringify(r).slice(0, 1200)
    } catch {
      return ''
    }
  }
  return ''
}

function summarize(value, max) {
  if (value == null) return ''
  if (typeof value === 'string') return value.slice(0, max)
  try {
    return JSON.stringify(value).slice(0, max)
  } catch {
    return String(value).slice(0, max)
  }
}

