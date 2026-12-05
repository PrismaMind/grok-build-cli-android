/**
 * Turn footer and session usage for the phone.
 * Shows only keys present on the object. Never invents a zero total.
 */
import { spawn } from 'node:child_process'

export const MISSING_USAGE = 'no usage recorded'
export const INTERRUPTED = 'interrupted'
export const COST_SCALE = 1e10

const USAGE_KEYS = [
  'turnNumber',
  'endedAt',
  'inputTokens',
  'outputTokens',
  'cachedReadTokens',
  'cacheCreationTokens',
  'reasoningTokens',
  'totalTokens',
  'modelCalls',
  'turnCount',
  'primaryModelId',
]

const DURATION_KEYS = ['apiDurationMs', 'elapsed_ms']

export function formatAcceptedAt(ms) {
  const d = new Date(Number(ms))
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

function present(obj, key) {
  if (!obj || typeof obj !== 'object') return false
  if (!Object.prototype.hasOwnProperty.call(obj, key)) return false
  return obj[key] !== undefined && obj[key] !== null
}

export function formatCost(ticks) {
  const n = Number(ticks)
  if (!Number.isFinite(n)) return ''
  const value = n / COST_SCALE
  const neg = value < 0
  const raw = Math.abs(value).toFixed(10).replace(/\.?0+$/, '')
  return `cost ${neg ? '-' : ''}${raw === '' ? '0' : raw}`
}

export function timingLine({ acceptedAt, endedAt, killed } = {}) {
  if (acceptedAt == null || endedAt == null) return ''
  const a = Number(acceptedAt)
  const e = Number(endedAt)
  if (!Number.isFinite(a) || !Number.isFinite(e)) return ''
  const duration = Math.max(0, e - a)
  let line = `${formatAcceptedAt(a)} · ${duration} ms`
  if (killed) line += ` · ${INTERRUPTED}`
  return line
}

/** Render the keys this object actually has. No usage object → the missing sentence. */
export function usageBody(usage) {
  if (!usage || typeof usage !== 'object' || Array.isArray(usage)) return MISSING_USAGE
  const lines = []
  for (const key of USAGE_KEYS) {
    if (present(usage, key)) lines.push(`${key} ${usage[key]}`)
  }
  if (present(usage, 'costUsdTicks')) {
    const price = formatCost(usage.costUsdTicks)
    if (price) lines.push(price)
  }
  const durations = []
  for (const key of DURATION_KEYS) {
    if (present(usage, key)) durations.push(`${key} ${usage[key]}`)
  }
  if (!lines.length) return [MISSING_USAGE, ...durations].filter(Boolean).join('\n')
  return [...lines, ...durations].join('\n')
}

export function describeTurn(fields = {}) {
  const parts = []
  const timing = timingLine(fields)
  if (timing) parts.push(timing)
  if (fields.usageError) {
    parts.push(String(fields.usageError))
    return parts.join('\n')
  }
  const merged = {}
  let any = false
  if (fields.usage && typeof fields.usage === 'object' && !Array.isArray(fields.usage)) {
    Object.assign(merged, fields.usage)
    any = true
  }
  if (fields.apiDurationMs != null && !present(merged, 'apiDurationMs')) {
    merged.apiDurationMs = fields.apiDurationMs
    any = true
  }
  if (fields.elapsed_ms != null && !present(merged, 'elapsed_ms')) {
    merged.elapsed_ms = fields.elapsed_ms
    any = true
  }
  parts.push(any ? usageBody(merged) : MISSING_USAGE)
  return parts.join('\n')
}

export function footerFromUpdate(update) {
  if (!update || update.sessionUpdate !== 'turn_completed') return ''
  const fields = {}
  if (update.usage && typeof update.usage === 'object') fields.usage = update.usage
  if (update.elapsed_ms != null) fields.elapsed_ms = update.elapsed_ms
  if (update.apiDurationMs != null) fields.apiDurationMs = update.apiDurationMs
  return describeTurn(fields)
}

export function classifyUsage(text) {
  const raw = String(text || '')
  const line = raw.split(/\r?\n/).map((l) => l.trim()).find((l) => /Turn \d+ not found/.test(l))
  if (line) return { kind: 'error', text: line }
  if (/No usage recorded/i.test(raw)) return { kind: 'missing' }
  const start = raw.indexOf('{')
  const end = raw.lastIndexOf('}')
  if (start >= 0 && end > start) {
    try {
      const json = JSON.parse(raw.slice(start, end + 1))
      if (json && typeof json === 'object') return { kind: 'json', json }
    } catch {
      /* not json */
    }
  }
  if (!raw.trim()) return { kind: 'missing' }
  return { kind: 'error', text: raw.trim() }
}

export function pickUsage(json, turnNumber) {
  if (json == null || typeof json !== 'object') return { kind: 'missing' }
  if (turnNumber == null || turnNumber === '') {
    if (json.session && typeof json.session === 'object') return { kind: 'json', json: json.session }
    return { kind: 'json', json }
  }
  const n = Number(turnNumber)
  if (Array.isArray(json.turns)) {
    const found = json.turns.find((t) => Number(t?.turnNumber) === n)
    if (!found) return { kind: 'error', text: `Turn ${n} not found` }
    return { kind: 'json', json: found }
  }
  if (Number(json.turnNumber) === n) return { kind: 'json', json }
  return { kind: 'error', text: `Turn ${n} not found` }
}

export function sessionUsagePlan({ active, sessionId } = {}) {
  if (active || !sessionId) return null
  return ['usage', String(sessionId)]
}

export function turnUsagePlan({ active, hasUsage, sessionId, turnNumber } = {}) {
  if (hasUsage || active || !sessionId) return null
  if (turnNumber == null || turnNumber === '') return null
  return ['usage', String(sessionId), String(turnNumber)]
}

function refuses(args) {
  return args.some((arg) => arg === 'session/load' || arg === '--restore-code')
}

function defaultSpawn(bin, args, timeoutMs) {
  return new Promise((resolve) => {
    let child
    try {
      child = spawn(bin, args, { windowsHide: true })
    } catch {
      resolve('')
      return
    }
    let out = ''
    const timer = setTimeout(() => {
      try { child.kill() } catch { /* already gone */ }
      resolve(out)
    }, timeoutMs)
    child.stdout?.on('data', (d) => { out += d })
    child.stderr?.on('data', (d) => { out += d })
    child.on('error', () => {
      clearTimeout(timer)
      resolve(out)
    })
    child.on('close', () => {
      clearTimeout(timer)
      resolve(out)
    })
  })
}

/** spawnImpl(bin, args) returns stdout+stderr text. Default spawn is the real grok binary. */
export async function runUsage(bin, args, spawnImpl, timeoutMs = 8000) {
  const list = (Array.isArray(args) ? args : []).map(String)
  if (refuses(list)) return { kind: 'error', text: 'refused' }
  const text = spawnImpl ? await spawnImpl(bin, list) : await defaultSpawn(bin, list, timeoutMs)
  return classifyUsage(text)
}

export async function fillTurnUsage({ bin, active, hasUsage, sessionId, turnNumber, spawnImpl }) {
  const plan = turnUsagePlan({ active, hasUsage, sessionId, turnNumber })
  if (!plan) return { kind: 'missing' }
  const result = await runUsage(bin, plan, spawnImpl)
  if (!result || result.kind !== 'json') return result || { kind: 'missing' }
  return pickUsage(result.json, turnNumber)
}

export async function fillSessionUsage({ bin, active, sessionId, spawnImpl }) {
  const plan = sessionUsagePlan({ active, sessionId })
  if (!plan) return { kind: 'missing' }
  const result = await runUsage(bin, plan, spawnImpl)
  if (!result || result.kind !== 'json') return result || { kind: 'missing' }
  return pickUsage(result.json, null)
}

export function renderClassified(result) {
  if (!result || result.kind === 'missing') return MISSING_USAGE
  if (result.kind === 'error') return result.text || MISSING_USAGE
  return usageBody(result.json)
}

export function createTurnRecords() {
  const current = new Map()
  const finished = new Map()
  const snapshot = (sessionId) => ({ ...(current.get(sessionId) || {}) })
  return {
    beginTurn(sessionId, now = Date.now(), turnIndex = 0) {
      const index = Number(turnIndex)
      current.set(sessionId, {
        acceptedAt: now,
        turnIndex: Number.isInteger(index) && index >= 0 ? index : 0,
      })
      return now
    },
    noteTurnUsage(sessionId, update) {
      if (!sessionId || !update || update.sessionUpdate !== 'turn_completed') return
      const prev = current.get(sessionId) || {}
      const next = { ...prev }
      if (update.usage && typeof update.usage === 'object') next.usage = update.usage
      if (update.elapsed_ms != null) next.elapsed_ms = update.elapsed_ms
      if (update.apiDurationMs != null) next.apiDurationMs = update.apiDurationMs
      const tn = update.turnNumber ?? update.usage?.turnNumber
      if (tn != null && tn !== '') next.turnNumber = tn
      current.set(sessionId, next)
    },
    noteFilled(sessionId, patch) {
      const prev = current.get(sessionId) || {}
      current.set(sessionId, { ...prev, ...patch, resolved: true })
    },
    read(sessionId) {
      return snapshot(sessionId)
    },
    archive(sessionId) {
      const rec = snapshot(sessionId)
      if (rec.acceptedAt == null && (rec.turnNumber == null || rec.turnNumber === '')) return rec
      const list = (finished.get(sessionId) || []).slice()
      const tn = rec.turnNumber
      let idx = -1
      if (tn != null && tn !== '') idx = list.findIndex((row) => Number(row.turnNumber) === Number(tn))
      else idx = list.findIndex((row) => row.acceptedAt === rec.acceptedAt)
      const copy = { ...rec }
      if (idx >= 0) list[idx] = copy
      else list.push(copy)
      finished.set(sessionId, list)
      return copy
    },
    historyClocks(sessionId) {
      return (finished.get(sessionId) || []).map((row) => ({ ...row }))
    },
  }
}

export function turnEndPayload(record, { endedAt, killed } = {}) {
  const fields = {
    acceptedAt: record?.acceptedAt,
    endedAt,
    killed: !!killed,
  }
  if (record?.usage && typeof record.usage === 'object') fields.usage = record.usage
  if (record?.elapsed_ms != null) fields.elapsed_ms = record.elapsed_ms
  if (record?.apiDurationMs != null) fields.apiDurationMs = record.apiDurationMs
  if (record?.usageError) fields.usageError = record.usageError
  const wire = {}
  if (fields.acceptedAt != null) wire.acceptedAt = fields.acceptedAt
  if (fields.endedAt != null) wire.endedAt = fields.endedAt
  if (killed) wire.interrupted = true
  if (fields.usage) wire.usage = fields.usage
  if (fields.elapsed_ms != null) wire.elapsed_ms = fields.elapsed_ms
  if (fields.apiDurationMs != null) wire.apiDurationMs = fields.apiDurationMs
  if (fields.usageError) wire.usageError = fields.usageError
  wire.footer = describeTurn(fields)
  return wire
}

export async function completeTurn(records, { sessionId, killed, endedAt, active, bin, spawnImpl }) {
  const rec = records.read(sessionId)
  const hasUsage = !!(rec.usage && typeof rec.usage === 'object')
  if (!hasUsage && !rec.usageError && !rec.resolved) {
    const filled = await fillTurnUsage({
      bin,
      active,
      hasUsage: false,
      sessionId,
      turnNumber: rec.turnNumber ?? null,
      spawnImpl,
    })
    const patch = { resolved: true }
    if (filled?.kind === 'json') patch.usage = filled.json
    else if (filled?.kind === 'error') patch.usageError = filled.text
    records.noteFilled(sessionId, patch)
  }
  const latest = records.read(sessionId)
  records.noteFilled(sessionId, { endedAt, killed: !!killed })
  records.archive(sessionId)
  return turnEndPayload(latest, { endedAt, killed })
}

function footerHasUsage(footer) {
  return /(?:^|\n)(?:turnNumber|inputTokens|outputTokens|cachedReadTokens|cacheCreationTokens|reasoningTokens|totalTokens|modelCalls|turnCount|primaryModelId|cost) /.test(String(footer || ''))
}

/** One assistant per user turn. A tool-only turn stays null so it cannot steal an earlier bubble. */
export function turnAssistants(items) {
  const groups = []
  let current = []
  const flush = () => {
    if (!current.length) return
    groups.push([...current].reverse().find((it) => it.kind === 'assistant') || null)
    current = []
  }
  for (const it of items) {
    if (it.kind === 'user' && current.length) flush()
    current.push(it)
  }
  flush()
  return groups
}

function applyClock(clock, target) {
  if (!clock || !target) return
  const timing = timingLine({
    acceptedAt: clock.acceptedAt,
    endedAt: clock.endedAt,
    killed: !!clock.killed,
  })
  const filled = !!(clock.usage && typeof clock.usage === 'object') || !!clock.usageError
  if (!timing && !filled) return
  const footer = String(target.footer || '')
  if (filled && !footerHasUsage(footer)) {
    target.footer = describeTurn({
      acceptedAt: clock.acceptedAt,
      endedAt: clock.endedAt,
      killed: !!clock.killed,
      usage: clock.usage,
      elapsed_ms: clock.elapsed_ms,
      apiDurationMs: clock.apiDurationMs,
      usageError: clock.usageError,
    })
    return
  }
  if (!timing || footer.includes(timing)) return
  target.footer = footer ? `${timing}\n${footer}` : timing
}

/** Count user groups already in history, then remember that index for this accept. */
export function acceptTurn(records, sessionId, priorItems, now = Date.now()) {
  const turnIndex = turnAssistants(priorItems).length
  return records.beginTurn(sessionId, now, turnIndex)
}

/** Apply each archived clock only to the assistant group captured at accept. */
export function stampClock(items, clock) {
  if (!Array.isArray(items) || !clock) return items
  const groups = turnAssistants(items)
  const clocks = (Array.isArray(clock) ? clock : [clock]).filter(Boolean)
  for (const one of clocks) {
    if (one.turnIndex == null || one.turnIndex === '') continue
    const idx = Number(one.turnIndex)
    if (!Number.isInteger(idx) || idx < 0 || idx >= groups.length) continue
    const target = groups[idx]
    if (!target) continue
    applyClock(one, target)
  }
  return items
}
