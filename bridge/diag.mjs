/**
 * Sprint 3 log lines, ACP timeout, stop sentence, and stderr rotation.
 * These functions do not print prompt text or the bridge token.
 */
import fs from 'node:fs'

export const ACP_REQUEST_TIMEOUT_MS = 120_000

/** session/prompt stays open until the agent answers or the process exits. */
export function promptRequestTimeoutMs() {
  return 0
}
export const STDERR_MAX_BYTES = 1_048_576

export function acpTimeoutError(method) {
  return new Error(`ACP timeout ${method}`)
}

/** A killed bridge agent leaves the desktop TUI on the same session running. */
export function stopNotice(how) {
  if (how === 'killed') return 'The desktop window with the same session is still running.'
  return ''
}

export function journalFields({ pid, event, code, stop, line } = {}) {
  const row = {}
  if (pid != null) row.pid = pid
  if (event) row.event = event
  if (code !== undefined && code !== null) row.exit = code
  if (stop === 'cancelled' || stop === 'killed') row.stop = stop
  if (line) row.line = String(line).slice(0, 500)
  return row
}

/** Exit line for a stopped agent: pid, numeric or null exit, and cancelled or killed. */
export function exitFields({ pid, code, signal, stop } = {}) {
  const signalName = signal == null || signal === '' ? '' : String(signal)
  const how = stop === 'cancelled' || stop === 'killed' ? stop : (signalName ? 'killed' : '')
  const row = {
    pid,
    event: 'exit',
    exit: typeof code === 'number' && Number.isFinite(code) ? code : null,
  }
  if (how) row.stop = how
  if (signalName) row.signal = signalName
  return row
}

export function appendJournal(file, fields) {
  const body = fields && fields.event === 'exit' ? exitFields(fields) : journalFields(fields)
  const row = { t: new Date().toISOString(), ...body }
  fs.appendFileSync(file, `${JSON.stringify(row)}\n`)
  return row
}

export function watchAgentExit(proc, file, stopOf) {
  const pid = proc.pid
  proc.on('exit', (code, signal) => {
    const stop = typeof stopOf === 'function' ? stopOf(proc) : stopOf
    appendJournal(file, { pid, event: 'exit', code, signal, stop })
  })
}

export function rotationPlan(size, incoming, maxBytes = STDERR_MAX_BYTES) {
  return size + incoming > maxBytes ? 'rotate' : 'append'
}

export function writeStderr(file, text, maxBytes = STDERR_MAX_BYTES) {
  const body = String(text || '')
  if (!body) return 'skip'
  const chunk = body.endsWith('\n') ? body : `${body}\n`
  let size = 0
  try {
    size = fs.statSync(file).size
  } catch {
    size = 0
  }
  const plan = rotationPlan(size, Buffer.byteLength(chunk), maxBytes)
  if (plan === 'rotate') {
    const bak = `${file}.1`
    try {
      fs.rmSync(bak, { force: true })
    } catch {
      /* no previous rotation */
    }
    try {
      if (fs.existsSync(file)) fs.renameSync(file, bak)
    } catch {
      try {
        fs.writeFileSync(file, chunk)
      } catch {
        /* the file is locked; the next append still caps growth on the next success */
      }
      return plan
    }
  }
  fs.appendFileSync(file, chunk)
  return plan
}
