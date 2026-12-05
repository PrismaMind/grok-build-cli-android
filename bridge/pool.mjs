/**
 * One grok agent process per phone session, plus one unbound standby.
 * The same session id always returns the agent already bound to it.
 * A leader client is a separate process for a session the shared leader
 * already holds. It is not taken from the standby.
 */

import { OTHER_WINDOW_TEXT } from './unfinished.mjs'

import { planApprovalEvent } from './plan.mjs'

const DEFAULT_IDLE_MS = 15 * 60 * 1000

/** True while this session still has work the idle reap must not kill. */
export function agentWorkPending(agent, { turnDepth = 0, waiting = 0 } = {}) {
  if (turnDepth > 0 || waiting > 0) return true
  if (!agent) return false
  if (agent.turn) return true
  if ((agent.pending?.size || 0) > 0) return true
  if ((agent.permissionWait?.size || 0) > 0) return true
  if ((agent.planWait?.size || 0) > 0) return true
  return false
}

/**
 * How many bound sessions still have work.
 * The standby catalog process is not a session and does not count.
 * [isBusy] is the bridge's sessionBusy, which calls agentWorkPending.
 */
export function countBusySessions(entries, isBusy) {
  if (typeof isBusy !== 'function') return 0
  let count = 0
  for (const entry of entries) {
    if (!entry || entry.standby) continue
    if (isBusy(entry.id, entry.agent)) count += 1
  }
  return count
}

export function createAgentPool({ createAgent, now = () => Date.now() } = {}) {
  if (typeof createAgent !== 'function') throw new Error('createAgent required')
  const bound = new Map()
  const inflight = new Map()
  let standby = null
  let ask = false

  function prepare(agent) {
    agent.lastUsed = now()
    if (typeof agent.setAskWriteShell === 'function') agent.setAskWriteShell(ask)
    return agent
  }

  function ensureStandby() {
    if (!standby) standby = prepare(createAgent())
    return standby
  }

  function takeUnbound() {
    const taken = ensureStandby()
    standby = null
    ensureStandby()
    return taken
  }

  function kill(agent) {
    try {
      agent?.proc?.kill()
    } catch {
      /* already gone */
    }
  }

  function claim(id, leader) {
    const again = bound.get(id)
    if (again && (again.leader || !leader)) {
      again.lastUsed = now()
      return again
    }
    if (again && leader && !again.leader) {
      if (agentWorkPending(again)) throw new Error(OTHER_WINDOW_TEXT)
      bound.delete(id)
      kill(again)
    }
    const agent = leader ? prepare(createAgent({ leader: true })) : takeUnbound()
    agent.leader = leader === true
    agent.boundSession = id
    bound.set(id, agent)
    agent.lastUsed = now()
    return agent
  }

  async function agentFor(sessionId, options = {}) {
    const leader = options.leader === true
    const id = String(sessionId || '')
    if (!id) throw new Error('sessionId required')
    const existing = bound.get(id)
    if (existing && (existing.leader || !leader)) {
      existing.lastUsed = now()
      return existing
    }
    const pending = inflight.get(id)
    if (pending) return pending
    const job = Promise.resolve().then(() => claim(id, leader))
    inflight.set(id, job)
    try {
      return await job
    } finally {
      if (inflight.get(id) === job) inflight.delete(id)
    }
  }

  async function bindNewSession(cwd, open) {
    const agent = takeUnbound()
    try {
      const result = await open(agent, cwd)
      const id = result && typeof result.sessionId === 'string' ? result.sessionId : ''
      if (!id) throw new Error('sessionId missing')
      const previous = bound.get(id)
      if (previous && previous !== agent) {
        if (previous.turn) {
          kill(agent)
          throw new Error('session already has an agent')
        }
        bound.delete(id)
        kill(previous)
      }
      agent.boundSession = id
      agent.loaded = agent.loaded || { sessionId: id, cwd }
      bound.set(id, agent)
      agent.lastUsed = now()
      return { agent, result }
    } catch (err) {
      if (!boundHas(agent)) kill(agent)
      throw err
    }
  }

  function boundHas(agent) {
    for (const value of bound.values()) if (value === agent) return true
    return false
  }

  function eachAgent(fn) {
    if (standby) fn(standby)
    for (const agent of bound.values()) fn(agent)
  }

  function setAsk(value) {
    ask = value === true
    eachAgent((agent) => agent.setAskWriteShell?.(ask))
    return ask
  }

  function answerPermission(acpId, optionId) {
    const agents = standby ? [standby, ...bound.values()] : [...bound.values()]
    return agents.some((agent) => agent.answerPermission?.(acpId, optionId) === true)
  }

  function answerPlan(sessionId, acpId, outcome, feedback) {
    const id = String(sessionId || '')
    const agents = standby ? [standby, ...bound.values()] : [...bound.values()]
    const targets = id ? agents.filter((agent) => agent.boundSession === id) : []
    return targets.some((agent) => agent.answerPlan?.(acpId, outcome, feedback) === true)
  }

  function pendingPlanApprovals() {
    const out = []
    eachAgent((agent) => {
      if (!agent.planWait) return
      for (const [acpId, params] of agent.planWait) {
        const event = planApprovalEvent(acpId, params, agent.boundSession || '')
        if (event) out.push(event)
      }
    })
    return out
  }

  function touch(agent) {
    if (agent) agent.lastUsed = now()
  }

  function reapIdle({ idleMs = DEFAULT_IDLE_MS, busy, clock } = {}) {
    const at = typeof clock === 'function' ? clock() : now()
    let oldestId = null
    let oldestAt = Infinity
    for (const [id, agent] of bound) {
      if (typeof busy === 'function' && busy(id, agent)) continue
      const used = agent.lastUsed || 0
      if (at - used < idleMs) continue
      if (used < oldestAt) {
        oldestAt = used
        oldestId = id
      }
    }
    if (!oldestId) return null
    const agent = bound.get(oldestId)
    bound.delete(oldestId)
    kill(agent)
    return oldestId
  }

  function killAll() {
    const agents = standby ? [standby, ...bound.values()] : [...bound.values()]
    standby = null
    bound.clear()
    for (const agent of agents) kill(agent)
  }

  function readyAgent() {
    if (standby?.ready) return standby
    for (const agent of bound.values()) if (agent.ready) return agent
    return standby
  }

  function busyCount(isBusy) {
    const entries = []
    if (standby) entries.push({ id: '', agent: standby, standby: true })
    for (const [id, agent] of bound) entries.push({ id, agent, standby: false })
    return countBusySessions(entries, isBusy)
  }

  function get(sessionId) {
    return bound.get(String(sessionId || '')) || null
  }

  return {
    ensureStandby,
    agentFor,
    bindNewSession,
    eachAgent,
    setAsk,
    ask: () => ask,
    answerPermission,
    answerPlan,
    pendingPlanApprovals,
    touch,
    reapIdle,
    killAll,
    readyAgent,
    busyCount,
    get,
    standbyAgent: () => standby,
    boundCount: () => bound.size,
    boundEntries: () => [...bound.entries()],
  }
}
