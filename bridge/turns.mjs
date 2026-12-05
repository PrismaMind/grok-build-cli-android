/**
 * One prompt at a time on this lane. Each phone session has its own lane.
 * immediate = CLI "send now": cancel the running turn, then run this text.
 * A plain send while a turn is running waits and does not cancel it.
 * A newer send-now drops a follow-up that has not started yet.
 */
export function createTurnLane({ interruptTimeoutMs = 12000 } = {}) {
  let latest = null
  let running = null

  function dropWaiting() {
    if (latest && latest !== running) latest.superseded = true
  }

  function submit({ immediate = false, cancel, run, onQueued }) {
    const prev = latest
    const state = { superseded: false, promise: null }
    const job = (async () => {
      if (prev) {
        if (immediate) {
          const victim = running
          if (victim) victim.superseded = true
          prev.superseded = true
          try {
            cancel?.()
          } catch {
            /* the running prompt still has to settle */
          }
          try {
            await waitFor(prev.promise, interruptTimeoutMs)
          } catch (err) {
            if (victim && victim.superseded) victim.superseded = false
            if (prev.superseded) prev.superseded = false
            throw err
          }
        } else {
          onQueued?.()
          await prev.promise.catch(() => {})
        }
      }
      if (state.superseded) return { outcome: 'skipped' }
      running = state
      try {
        const result = await run()
        if (state.superseded) return { outcome: 'replaced', result }
        return { outcome: 'end', result }
      } catch (error) {
        if (state.superseded) return { outcome: 'replaced', error }
        throw error
      } finally {
        if (running === state) running = null
      }
    })()
    state.promise = job
    latest = state
    job.catch(() => {})
    return job
  }

  return { submit, dropWaiting }
}

function waitFor(promise, timeoutMs) {
  return new Promise((resolve, reject) => {
    let settled = false
    const finish = (fn) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      fn()
    }
    const timer = setTimeout(() => {
      finish(() => reject(new Error('failed to interrupt turn')))
    }, timeoutMs)
    promise.then(
      () => finish(() => resolve()),
      () => finish(() => resolve()),
    )
  })
}
