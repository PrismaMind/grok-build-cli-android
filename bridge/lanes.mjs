/**
 * One wait queue and one turn lane per phone session.
 * A running turn stores an ordinary follow-up only on that session.
 * Another session stays idle and can start.
 */
import { classifySend, createWaitQueue } from './queue.mjs'
import { createTurnLane } from './turns.mjs'

export function createSessionLanes() {
  const bySession = new Map()
  let seq = 1

  function lane(sessionId) {
    const id = String(sessionId || '')
    let row = bySession.get(id)
    if (!row) {
      row = {
        sessionId: id,
        turnLane: createTurnLane(),
        waitQueue: createWaitQueue({ nextId: () => String(seq++) }),
        turnDepth: 0,
        queueEpoch: 0,
        queueRev: 0,
      }
      bySession.set(id, row)
    }
    return row
  }

  function classify(sessionId, { immediate, text } = {}) {
    const row = lane(sessionId)
    return classifySend({ busy: row.turnDepth > 0, immediate, text })
  }

  function rowsFor(sessionId) {
    if (sessionId) {
      const row = bySession.get(String(sessionId))
      return row ? [row] : []
    }
    return [...bySession.values()]
  }

  function edit(sessionId, id, text) {
    for (const row of rowsFor(sessionId)) {
      const items = row.waitQueue.edit(id, text)
      if (items) return { sessionId: row.sessionId, items }
    }
    return null
  }

  function discard(sessionId, id) {
    for (const row of rowsFor(sessionId)) {
      const items = row.waitQueue.discard(id)
      if (items) return { sessionId: row.sessionId, items }
    }
    return null
  }

  /** Pull one waiting text out so it can run now. The rest stay in order. */
  function take(sessionId, id) {
    for (const row of rowsFor(sessionId)) {
      const item = row.waitQueue.take(id)
      if (!item) continue
      return { sessionId: row.sessionId, item, items: row.waitQueue.list() }
    }
    return null
  }

  function snapshot(sessionId) {
    const row = bySession.get(String(sessionId || ''))
    if (!row) return { rev: 0, items: [] }
    return { rev: row.queueRev || 0, items: row.waitQueue.list() }
  }

  return { lane, classify, edit, discard, take, snapshot }
}

/** How many texts are still waiting. A finished turn with any left is not done. */
export function queueLeft(items) {
  const n = Array.isArray(items) ? items.length : 0
  return n > 0 ? n : 0
}
