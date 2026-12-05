/**
 * Session-row fork menu. Hide Fork only after JSON-RPC -32601.
 * The call is x.ai/session/fork. It is not a chat prompt and not /fork.
 * Argument fields stay at the session id until a live answer names more.
 */

export function forkMenu(answer) {
  const code = answer && typeof answer === 'object' ? answer.code : answer
  if (code === -32601) return { show: false, label: '', choices: [] }
  return {
    show: true,
    label: 'Fork',
    choices: [
      { id: 'same-tree', label: 'Same tree' },
      { id: 'worktree', label: 'Worktree' },
    ],
  }
}

export function forkCall({ sessionId, choice }) {
  const picked = String(choice || '')
  if (picked !== 'same-tree' && picked !== 'worktree') throw new Error('bad fork choice')
  const sid = String(sessionId || '').trim()
  if (!sid) throw new Error('sessionId required')
  return {
    method: 'x.ai/session/fork',
    params: { sessionId: sid },
    choice: picked,
  }
}

export function forkIsPrompt(call) {
  const method = String(call?.method || '')
  if (method.includes('prompt') || method === '/fork') return true
  const params = JSON.stringify(call?.params ?? {})
  const choice = String(call?.choice || '')
  return params.includes('/fork') || choice.includes('/fork')
}
