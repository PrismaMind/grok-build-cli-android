/** Write/shell permission card. Default stays --always-approve. */
export const AGENT_ARGS = ['agent', '--always-approve', '--no-leader', 'stdio']
export const LEADER_AGENT_ARGS = ['agent', '--always-approve', '--leader', 'stdio']
export const ASK_WRITE_SHELL_DEFAULT = false
export const ASK_SWITCH_LABEL = 'Ask before write & shell'
export const DELETE_DENY = { optionId: 'reject-once', name: 'Deny deletion' }

const DELETE_RE = /delet|unlink|\brm\b|remove|rmdir/i
const DENY_RE = /deny|reject/i
const ALLOW_RE = /allow/i

export function optionIdOf(option) {
  if (!option || typeof option !== 'object') return ''
  return String(option.optionId || option.id || '').trim()
}

export function optionNameOf(option) {
  if (!option || typeof option !== 'object') return ''
  return String(option.name || option.label || option.kind || '').trim()
}

export function optionDeniesDeletion(option) {
  return DENY_RE.test(`${optionIdOf(option)} ${optionNameOf(option)}`)
}

export function normalizeOptions(raw) {
  if (!Array.isArray(raw)) return []
  const out = []
  for (const option of raw) {
    const optionId = optionIdOf(option)
    const name = optionNameOf(option)
    if (!optionId && !name) continue
    out.push({ optionId: optionId || name, name: name || optionId })
  }
  return out
}

/** First allow-like id, or allow-once when the request has no options. */
export function allowOptionId(options) {
  const list = normalizeOptions(options)
  const allow = list.find((option) => ALLOW_RE.test(`${option.optionId} ${option.name}`))
  if (allow) return allow.optionId
  if (list.length === 0) return 'allow-once'
  return list[0].optionId || 'allow-once'
}

export function requestLooksLikeDeletion(request) {
  const tool = request?.toolCall || request?.tool || null
  const blob = JSON.stringify(tool || request?.title || '')
  return DELETE_RE.test(blob)
}

/**
 * Switch off: no card, immediate allow outcome.
 * Switch on: the request options, plus a deletion denial when the call deletes and none of them deny.
 */
export function permissionDecision(ask, request) {
  const source = request?.options || request?.params?.options
  const options = normalizeOptions(source)
  if (ask !== true) {
    return {
      card: null,
      outcome: { outcome: 'selected', optionId: allowOptionId(options) },
    }
  }
  const card = options.slice()
  if (requestLooksLikeDeletion(request) && !card.some(optionDeniesDeletion)) {
    card.push({ ...DELETE_DENY })
  }
  if (card.length === 0) {
    return {
      card: null,
      outcome: { outcome: 'selected', optionId: 'allow-once' },
    }
  }
  return { card, outcome: null }
}

/**
 * JSON-RPC result for session/request_permission.
 * Grok reads result.outcome as the tagged object, so a flat
 * { outcome: 'selected', optionId } is not a result.
 */
export function permissionAcpResult(optionId) {
  const choice = permissionChoice(optionId)
  if (!choice) return null
  return { outcome: { outcome: 'selected', optionId: choice.optionId } }
}

/** Immediate nested allow, or a non-empty card. An empty card does not wait. */
export function permissionReply(ask, request) {
  const decision = permissionDecision(ask, request)
  const card = Array.isArray(decision.card) && decision.card.length > 0 ? decision.card : null
  if (!card) {
    const optionId = decision.outcome?.optionId || 'allow-once'
    return { wait: false, card: null, result: permissionAcpResult(optionId) }
  }
  return { wait: true, card, result: null }
}

/** Picked card choice. session/load is not an option id. */
export function permissionChoice(optionId) {
  const id = String(optionId ?? '').trim()
  if (!id || id === 'session/load') return null
  return { outcome: 'selected', optionId: id }
}

export function permissionChoiceMessage(acpId, optionId) {
  const choice = permissionChoice(optionId)
  if (!choice || acpId == null || acpId === '') return null
  return { type: 'permission_choice', acpId, optionId: choice.optionId }
}
