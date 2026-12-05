/**
 * Schedule a bridge restart outside the phone agent's process tree.
 * The script returns as soon as Task Scheduler has the job. It does not
 * wait for the new node, and it must not print the bridge token.
 *
 * A restart that is not forced becomes ready only when no phone session
 * still has work. The replacer asks /health and obeys nextRestartStep.
 */
import fs from 'node:fs'
import path from 'node:path'
import { runProcess } from './update.mjs'

export const RESTART_TIMEOUT_MS = 20_000
export const REARM_MS = 15_000
export const READY_GRACE_MS = 5_000
export const FORCE_WAIT_MS = 20_000

export function restartCommand(repoRoot, { force = false } = {}) {
  const args = ['-NoProfile', '-File', path.join(repoRoot, 'scripts', 'restart-bridge.ps1')]
  if (force) args.push('-Force')
  return { file: 'pwsh', args }
}

export function parseRestartTranscript(text, code) {
  const raw = String(text || '')
  const scheduled = raw.includes('RESTART_SCHEDULED')
  const already = raw.includes('RESTART_ALREADY_PENDING')
  if (code === 0 && (scheduled || already)) {
    const delay = raw.match(/DELAY_SEC=(\d+)/)
    return {
      ok: true,
      scheduled: true,
      already,
      delaySeconds: delay ? Number(delay[1]) : null,
    }
  }
  const line = raw.trim().split(/\r?\n/).filter(Boolean).slice(-4).join(' ').slice(0, 300)
  return {
    ok: false,
    scheduled: false,
    already: false,
    delaySeconds: null,
    error: line || 'failed to schedule restart',
  }
}

export async function scheduleBridgeRestart(repoRoot, run = runProcess, { force = false } = {}) {
  const ran = await run(restartCommand(repoRoot, { force }), { timeoutMs: RESTART_TIMEOUT_MS })
  return parseRestartTranscript(ran.text, ran.code)
}

/** A missing file is not a request. A present file that does not parse still waits, and it is not force. */
export function parseRestartRequest(text) {
  if (text == null) return { pending: false, force: false }
  try {
    const obj = JSON.parse(String(text))
    return { pending: true, force: obj?.force === true }
  } catch {
    return { pending: true, force: false }
  }
}

/** Ready only while a request is pending and nothing is busy, unless this restart is forced. */
export function restartReady({ pending, force, busyCount } = {}) {
  if (pending !== true) return false
  if (force === true) return true
  return Number(busyCount) === 0
}

/** A bridge restart does not wait for phone work. The host gate still does. */
export function bridgeRestartReady({ pending } = {}) {
  return pending === true
}

export function bridgeHealthRestart({ requestText, busyCount } = {}) {
  const view = healthRestart({ requestText, busyCount })
  return { ...view, ready: bridgeRestartReady({ pending: view.pending }) }
}

export function healthRestart({ requestText, busyCount } = {}) {
  const request = parseRestartRequest(requestText)
  const count = Number(busyCount)
  const busy = Number.isFinite(count) && count >= 0 ? count : 0
  return {
    pending: request.pending,
    force: request.force,
    busyCount: busy,
    ready: restartReady({ pending: request.pending, force: request.force, busyCount: busy }),
  }
}

export function forceFromBody(body) {
  return body?.force === true
}

/** Start the waiter again only when the request file is still there and the task is not running. */
export function rearmDecision({ requestText, taskAlreadyRunning } = {}) {
  const request = parseRestartRequest(requestText)
  if (!request.pending) return { start: false, force: false }
  if (taskAlreadyRunning === true) return { start: false, force: request.force }
  return { start: true, force: request.force }
}

/**
 * What the replacer should do with one /health reading.
 * Two ready answers graceMs apart replace. One ready does not.
 * Force waits forceWaitMs from startedAt, then replaces even while work remains.
 * A bridge that is down and whose port is free is started. A down bridge that still holds the port is left alone.
 */
export function nextRestartStep({
  pending = false,
  ready = false,
  force = false,
  readyAt = null,
  now = 0,
  startedAt = 0,
  healthUp = true,
  portFree = false,
  graceMs = READY_GRACE_MS,
  forceWaitMs = FORCE_WAIT_MS,
} = {}) {
  if (healthUp === false) {
    if (portFree === true) return { action: 'replace', readyAt: null, phase: 'replacing' }
    return { action: 'wait', readyAt: null, phase: 'waiting' }
  }
  if (pending !== true) return { action: 'cancel', readyAt: null, phase: 'cancelled' }
  if (force === true) {
    if (Number(now) - Number(startedAt) >= forceWaitMs) {
      return { action: 'replace', readyAt: null, phase: 'replacing' }
    }
    return { action: 'wait', readyAt: null, phase: 'waiting' }
  }
  if (ready !== true) return { action: 'wait', readyAt: null, phase: 'waiting' }
  const marked = readyAt == null || readyAt === '' ? null : Number(readyAt)
  if (marked == null || !Number.isFinite(marked)) {
    return { action: 'wait', readyAt: Number(now), phase: 'waiting' }
  }
  if (Number(now) - marked >= graceMs) {
    return { action: 'replace', readyAt: marked, phase: 'replacing' }
  }
  return { action: 'wait', readyAt: marked, phase: 'waiting' }
}

/**
 * Health from the running bridge.
 * A bridge that does not report restart yet is ready only when the caller
 * counted zero working phone sessions. It is not forced, so one busy reading
 * keeps the process up.
 */
export function restartObservation({ health, requestText, portFree = false, workingCount = null } = {}) {
  const restart = health && health.restart
  if (restart && typeof restart.pending === 'boolean') {
    const count = Number(restart.busyCount)
    return {
      healthUp: true,
      pending: restart.pending === true,
      ready: restart.ready === true,
      force: restart.force === true,
      busyCount: Number.isFinite(count) ? count : null,
      portFree: portFree === true,
    }
  }
  const request = parseRestartRequest(requestText)
  if (!health) {
    return {
      healthUp: false,
      pending: request.pending,
      ready: false,
      force: false,
      busyCount: null,
      portFree: portFree === true,
    }
  }
  const counted = Number(workingCount)
  const known = workingCount != null && workingCount !== '' && Number.isFinite(counted) && counted >= 0
  return {
    healthUp: true,
    pending: request.pending,
    ready: request.pending && known && counted === 0,
    force: false,
    busyCount: known ? counted : null,
    portFree: portFree === true,
  }
}

export function clearRestartRequest(filePath, unlinkSync = fs.unlinkSync) {
  try {
    unlinkSync(filePath)
  } catch (err) {
    if (!err || err.code !== 'ENOENT') throw err
  }
}
