import { modelStateOf } from './config.mjs'
import { permissionReply } from './permission.mjs'
import { HOST_PROTOCOL, errorFrame, okFrame } from './host-protocol.mjs'

/** The same permission message the agent emits while it waits. */
export function permissionCard(acpId, params, ask) {
  const body = params && typeof params === 'object' ? params : {}
  const reply = permissionReply(ask === true, body)
  if (!reply.wait || !Array.isArray(reply.card) || reply.card.length === 0) return null
  const tool = body.toolCall || body.tool || {}
  return {
    type: 'permission',
    acpId,
    sessionId: String(body.sessionId || ''),
    title: String(tool.title || body.title || 'Permission'),
    options: reply.card,
  }
}

export function hostStatusFromPool(pool, lanes, sessionBusy) {
  const busySessionIds = []
  const queues = {}
  const permissionPending = []
  const ask = pool.ask?.() === true
  for (const [id, agent] of pool.boundEntries()) {
    if (sessionBusy(id, agent)) busySessionIds.push(id)
    const items = lanes.snapshot(id).items
    if (items.length) queues[id] = items
    for (const [acpId, params] of agent.permissionWait || []) {
      const card = permissionCard(acpId, params, ask)
      if (card) permissionPending.push(card)
    }
  }
  return {
    op: 'status',
    protocol: HOST_PROTOCOL,
    pid: process.pid,
    busyCount: pool.busyCount(sessionBusy),
    busySessionIds,
    queues,
    pendingPlans: pool.pendingPlanApprovals(),
    permissionPending,
    modelState: modelStateOf(pool.readyAgent()?.capabilities),
  }
}

/** Messages a new phone socket must see again. Plans and permission cards are not in the journal. */
export function socketOpenMessages(status) {
  const out = []
  for (const plan of status?.pendingPlans || []) out.push(plan)
  for (const card of status?.permissionPending || []) {
    if (card?.type === 'permission' && Array.isArray(card.options) && card.options.length > 0) out.push(card)
  }
  return out
}

/** The frame handler the host process registers on 127.0.0.1:8788. */
export function createHostFrameHandler({ pool, lanes, sessionBusy, desktopWindow, handleWs }) {
  return async (frame, reply) => {
    if (frame?.op === 'status') {
      reply(okFrame(frame.id, hostStatusFromPool(pool, lanes, sessionBusy)))
      return
    }
    if (frame?.op === 'desktop') {
      reply(okFrame(frame.id, await desktopWindow(frame.sessionId)))
      return
    }
    if (frame?.op === 'phone') {
      const replies = []
      const fake = {
        readyState: 1,
        send(data) { replies.push(JSON.parse(data)) },
      }
      await handleWs(fake, frame.msg)
      reply(okFrame(frame.id, { replies }))
      return
    }
    reply(errorFrame(frame?.id, `unknown op ${frame?.op}`))
  }
}
