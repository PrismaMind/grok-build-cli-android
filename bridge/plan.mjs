/**
 * Plan screen text.
 * A live approval is the ACP ext method x.ai/exit_plan_mode, not a user prompt.
 * The handbook strings stay only so an old control list still has labels.
 */
export const APPROVE_TEXT = 'y'
export const REJECT_TEXT = 'Reject plan.'
export const PLAN_HINT = { name: '/plan', hint: 'Plan mode' }

const ENTRY_KEYS = ['content', 'priority', 'status']

function present(obj, key) {
  return !!obj && Object.hasOwn(obj, key) && obj[key] != null
}

function textValue(value) {
  if (value == null) return ''
  return String(value).trim()
}

export function planEntryLine(entry) {
  if (!entry || typeof entry !== 'object') return ''
  const parts = []
  const content = present(entry, 'content') ? textValue(entry.content) : ''
  if (content) parts.push(content)
  const priority = present(entry, 'priority') ? textValue(entry.priority) : ''
  if (priority) parts.push(`priority ${priority}`)
  const status = present(entry, 'status') ? textValue(entry.status) : ''
  if (status) parts.push(`status ${status}`)
  return parts.join(' · ')
}

export function pickPlanEntry(entry) {
  if (!entry || typeof entry !== 'object') return null
  const out = {}
  for (const key of ENTRY_KEYS) {
    if (present(entry, key)) out[key] = entry[key]
  }
  return Object.keys(out).length ? out : null
}

/** Last sessionUpdate plan in the jsonl tail. Extra keys are dropped. */
export function latestPlanEntries(lines) {
  let found = null
  for (const raw of lines || []) {
    if (!raw || !String(raw).trim()) continue
    let row
    try {
      row = typeof raw === 'string' ? JSON.parse(raw) : raw
    } catch {
      continue
    }
    const update = row?.params?.update || row?.update || row
    if (update?.sessionUpdate !== 'plan' || !Array.isArray(update.entries)) continue
    found = update.entries.map(pickPlanEntry).filter(Boolean)
  }
  return found || []
}

/** Only state and awaiting_plan_approval. Other plan_mode keys stay off the phone. */
export function planModeView(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null
  const view = {}
  if (present(raw, 'state')) view.state = raw.state
  if (present(raw, 'awaiting_plan_approval') && typeof raw.awaiting_plan_approval === 'boolean') {
    view.awaiting_plan_approval = raw.awaiting_plan_approval
  }
  return Object.keys(view).length ? view : null
}

export function planStateLine(view) {
  if (!view || typeof view !== 'object') return ''
  const parts = []
  if (present(view, 'state')) parts.push(String(view.state))
  if (present(view, 'awaiting_plan_approval')) {
    parts.push(view.awaiting_plan_approval ? 'awaiting approval' : 'not awaiting approval')
  }
  return parts.join(' · ')
}

/** Null hides Approve, the note field, and abandon. */
export function planControls(awaiting) {
  if (awaiting !== true) return null
  return { approve: APPROVE_TEXT, reject: REJECT_TEXT }
}

/** Blank note is not a prompt. */
export function planNoteText(note) {
  const text = String(note ?? '').trim()
  return text || null
}

/** `/plan`, `/rewind`, and `/undo` in hello are hints. Tapping them does not send a prompt. */
export function planSlashSend(name) {
  const text = String(name ?? '').trim()
  if (!text || text === '/plan' || text === '/rewind' || text === '/undo') return null
  return text
}

/** Wire name is x.ai/exit_plan_mode. The underscore form matches other x.ai ext methods. */
export function isExitPlanMethod(method) {
  const name = String(method || '')
  return name === 'x.ai/exit_plan_mode' || name === '_x.ai/exit_plan_mode'
}

/**
 * Client result for ExitPlanModeExtResponse.
 * approved implements, abandoned turns plan mode off, cancelled keeps planning.
 * feedback is only sent with cancelled, and a blank note is not an answer.
 */
export function planApprovalResult(outcome, feedback) {
  const kind = String(outcome || '')
  if (kind !== 'approved' && kind !== 'abandoned' && kind !== 'cancelled') return null
  const note = String(feedback ?? '').trim()
  if (kind === 'cancelled' && !note) return null
  const result = { outcome: kind }
  if (kind === 'cancelled') result.feedback = note
  return result
}

export function planApprovalEvent(acpId, params, fallbackSessionId) {
  if (acpId == null || acpId === '') return null
  const body = params && typeof params === 'object' ? params : {}
  const sessionId = String(body.sessionId || fallbackSessionId || '')
  return {
    type: 'plan_approval',
    acpId,
    sessionId,
    planContent: typeof body.planContent === 'string' ? body.planContent : '',
  }
}
