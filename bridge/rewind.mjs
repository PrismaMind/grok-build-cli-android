/**
 * User-bubble rewind gesture. Hide it only after JSON-RPC -32601.
 * The call stays in the rewind/* family. It is not /rewind, /undo, or a prompt.
 * Argument fields stay at the session id until a live answer names more.
 * --restore-code stays off.
 */

export const REWIND_FILES_STAY = 'Files on disk will remain unchanged.'

export function rewindGesture(answer) {
  const code = answer && typeof answer === 'object' ? answer.code : answer
  if (code === -32601) return { show: false, label: '', dialog: '' }
  return {
    show: true,
    label: 'Rewind conversation here',
    dialog: REWIND_FILES_STAY,
  }
}

export function rewindCall({ sessionId }) {
  const sid = String(sessionId || '').trim()
  if (!sid) throw new Error('sessionId required')
  return {
    method: 'rewind/to',
    params: { sessionId: sid },
  }
}

export function rewindIsPrompt(call) {
  const method = String(call?.method || '')
  if (method.includes('prompt') || method === '/rewind' || method === '/undo') return true
  if (method.includes('/rewind') || method.includes('/undo')) return true
  const params = JSON.stringify(call?.params ?? {})
  return params.includes('/rewind') || params.includes('/undo') || params.includes('--restore-code')
}
