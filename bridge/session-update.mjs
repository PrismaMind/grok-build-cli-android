/** ACP agent→client messages that carry a session update, including auto-compact. */
export function sessionUpdateParams(msg) {
  const method = msg?.method
  if (
    method === 'session/update' ||
    method === '_x.ai/session/update' ||
    method === 'x.ai/session/update'
  ) {
    return msg.params || {}
  }
  if (method === 'x.ai/session_notification' || method === '_x.ai/session_notification') {
    const params = msg.params || {}
    if (params.update) return params
    if (params.sessionUpdate) return { sessionId: params.sessionId, update: params }
  }
  return null
}
