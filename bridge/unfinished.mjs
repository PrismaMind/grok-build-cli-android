/**
 * Sprint 2 unfinished-turn bar.
 *
 * The bar is a pure function of the updates since the last real user
 * message, the session updated_at string, and whether that session is
 * already open in another window. It never starts a turn and never
 * enables --restore-code.
 */
export const OTHER_WINDOW_TEXT = 'Another window on the PC is running this session.'

const HANDOFF_HEADER = 'POST-COMPACTION REMINDER'

function asObject(row) {
  if (typeof row === 'string') {
    const trimmed = row.trim()
    if (!trimmed) return null
    try {
      return JSON.parse(trimmed)
    } catch {
      return null
    }
  }
  if (!row || typeof row !== 'object') return null
  return row
}

function unwrapUpdate(row) {
  const value = asObject(row)
  if (!value) return null
  return value.params?.update || value.update || (value.sessionUpdate ? value : null)
}

function chunkText(update) {
  const content = update?.content
  if (typeof content?.text === 'string') return content.text
  if (Array.isArray(content)) return content.map((part) => part?.content?.text || part?.text || '').join('')
  return update?.text || ''
}

function isRealUser(update) {
  if (update?.sessionUpdate !== 'user_message_chunk') return false
  const text = chunkText(update).trim()
  if (!text) return false
  if (text.startsWith(HANDOFF_HEADER)) return false
  if (text.startsWith('<system-reminder>')) return false
  return true
}

const OPEN_STATUS = new Set(['pending', 'in_progress', 'inprogress'])
const TURN_KINDS = new Set([
  'user_message_chunk',
  'tool_call',
  'tool_call_update',
  'turn_completed',
  'session_recap',
])

function sinceLastRealUser(rows) {
  const updates = []
  for (const row of rows || []) {
    const update = unwrapUpdate(row)
    if (update) updates.push(update)
  }
  let start = 0
  for (let i = 0; i < updates.length; i++) {
    if (isRealUser(updates[i])) start = i + 1
  }
  return updates.slice(start)
}

function collectTools(updates) {
  const tools = new Map()
  for (const update of updates) {
    if (update.sessionUpdate === 'tool_call') {
      const raw = update.rawInput || {}
      const id = update.toolCallId || `t${tools.size}`
      tools.set(id, {
        name: update.name || update._meta?.['x.ai/tool']?.name || update.title || 'tool',
        title: update.title || '',
        status: String(update.status || 'pending').toLowerCase(),
        command: String(raw.command || raw.cmd || update.command || ''),
      })
    } else if (update.sessionUpdate === 'tool_call_update') {
      const tool = tools.get(update.toolCallId)
      if (!tool) continue
      if (update.status) tool.status = String(update.status).toLowerCase()
      if (update.title) tool.title = update.title
      const raw = update.rawInput || {}
      const cmd = raw.command || raw.cmd || update.command
      if (cmd) tool.command = String(cmd)
    }
  }
  return [...tools.values()]
}

function toolLine(tool) {
  const name = String(tool.title || tool.name || 'tool').replace(/\s+/g, ' ').trim()
  const status = tool.status || 'pending'
  const command = String(tool.command || '').replace(/\s+/g, ' ').trim().slice(0, 160)
  return command ? `${name} [${status}] ${command}` : `${name} [${status}]`
}

export function lastToolLines(rows) {
  return collectTools(sinceLastRealUser(rows)).slice(-4).map(toolLine).join('\n')
}

export function sessionIsActive(activeRows, sessionId) {
  const id = String(sessionId || '')
  if (!id) return false
  return (activeRows || []).some((row) => {
    if (typeof row === 'string') return row === id
    return String(row?.session_id || '') === id
  })
}

export function unfinishedBar(rows, { updatedAt = '', otherWindow = false } = {}) {
  const slice = sinceLastRealUser(rows)
  const tools = collectTools(slice)
  const turnCompleted = slice.some((update) => update.sessionUpdate === 'turn_completed')
  const openTool = tools.some((tool) => OPEN_STATUS.has(tool.status))
  const active = Boolean(otherWindow)
  return {
    show: !turnCompleted || openTool,
    updatedAt: String(updatedAt || ''),
    otherWindow: active,
    readDefault: turnCompleted,
    notice: active ? OTHER_WINDOW_TEXT : '',
    toolLines: tools.slice(-4).map(toolLine).join('\n'),
  }
}

/** Read-only and another PC window send nothing. Continue sends the tool lines. */
export function continuePrompt({ read = false, otherWindow = false, toolLines = '' } = {}) {
  if (read || otherWindow) return null
  const lines = String(toolLines || '').trim()
  if (!lines) return null
  return [{ type: 'text', text: lines }]
}

export function slimTurnUpdate(update) {
  const kind = update?.sessionUpdate
  if (!TURN_KINDS.has(kind)) return null
  const raw = update.rawInput || {}
  const out = { sessionUpdate: kind }
  if (update.toolCallId) out.toolCallId = update.toolCallId
  if (update.title) out.title = update.title
  if (update.status) out.status = update.status
  const name = update.name || update._meta?.['x.ai/tool']?.name || ''
  if (name) out.name = name
  const command = raw.command || raw.cmd || update.command || ''
  if (command) out.command = String(command).slice(0, 200)
  if (kind === 'user_message_chunk') {
    const content = update.content
    const text = typeof content?.text === 'string'
      ? content.text
      : Array.isArray(content)
        ? content.map((part) => part?.content?.text || part?.text || '').join('')
        : update.text || ''
    if (text) out.text = String(text).slice(0, 200)
  }
  return out
}

export function turnPayload(rows) {
  const slice = sinceLastRealUser(rows)
  const tail = slice.length > 250 ? slice.slice(-250) : slice
  const turnUpdates = []
  for (const update of tail) {
    const slim = slimTurnUpdate(update)
    if (slim) turnUpdates.push(slim)
  }
  if (slice.length && !turnUpdates.some((update) => update.sessionUpdate === 'turn_completed')) {
    const completed = [...slice].reverse().find((update) => update.sessionUpdate === 'turn_completed')
    const slim = completed ? slimTurnUpdate(completed) : null
    if (slim) turnUpdates.push(slim)
  }
  return turnUpdates
}
