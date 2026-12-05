import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import test from 'node:test'
import { fileURLToPath } from 'node:url'
import { agentWorkPending, countBusySessions, createAgentPool } from './pool.mjs'
import { handleHttp } from './routes.mjs'
import {
  forceFromBody,
  bridgeHealthRestart,
  bridgeRestartReady,
  healthRestart,
  nextRestartStep,
  parseRestartTranscript,
  rearmDecision,
  restartCommand,
  restartObservation,
  restartReady,
} from './restart.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))

test('restart command points at the scheduler script', () => {
  const cmd = restartCommand('C:\\repo')
  assert.equal(cmd.file, 'pwsh')
  assert.deepEqual(cmd.args.slice(0, 2), ['-NoProfile', '-File'])
  assert.equal(cmd.args[2], path.join('C:\\repo', 'scripts', 'restart-bridge.ps1'))
  console.log('assert pass restart command points at the scheduler script')
})

test('scheduled and already-pending transcripts are accepted', () => {
  const scheduled = parseRestartTranscript('RESTART_SCHEDULED\nDELAY_SEC=20\n', 0)
  assert.equal(scheduled.ok, true)
  assert.equal(scheduled.scheduled, true)
  assert.equal(scheduled.already, false)
  assert.equal(scheduled.delaySeconds, 20)

  const pending = parseRestartTranscript('RESTART_ALREADY_PENDING\n', 0)
  assert.equal(pending.ok, true)
  assert.equal(pending.already, true)
  assert.equal(pending.delaySeconds, null)
  console.log('assert pass scheduled and already-pending transcripts are accepted')
})

test('a failed scheduler does not look scheduled', () => {
  const failed = parseRestartTranscript('Register-ScheduledTask: access denied\n', 1)
  assert.equal(failed.ok, false)
  assert.equal(failed.scheduled, false)
  assert.match(failed.error, /access denied/)
  console.log('assert pass a failed scheduler does not look scheduled')
})

test('a pending restart is ready only when nothing is busy, and force is ready at once', () => {
  assert.equal(restartReady({ pending: true, force: false, busyCount: 0 }), true)
  assert.equal(restartReady({ pending: true, force: false, busyCount: 2 }), false)
  assert.equal(restartReady({ pending: true, force: true, busyCount: 2 }), true)
  assert.equal(restartReady({ pending: false, force: false, busyCount: 0 }), false)
  assert.equal(restartReady({ pending: false, force: true, busyCount: 0 }), false)

  const idle = healthRestart({ requestText: '{"force":false}', busyCount: 0 })
  assert.deepEqual(idle, { pending: true, force: false, busyCount: 0, ready: true })
  const busy = healthRestart({ requestText: '{"force":false}', busyCount: 1 })
  assert.equal(busy.ready, false)
  assert.equal(busy.busyCount, 1)
  const forced = healthRestart({ requestText: '{"force":true}', busyCount: 4 })
  assert.equal(forced.force, true)
  assert.equal(forced.ready, true)
  const missing = healthRestart({ requestText: null, busyCount: 0 })
  assert.deepEqual(missing, { pending: false, force: false, busyCount: 0, ready: false })
  const bridgeBusy = bridgeHealthRestart({ requestText: '{"force":false}', busyCount: 1 })
  assert.equal(bridgeBusy.pending, true)
  assert.equal(bridgeBusy.busyCount, 1)
  assert.equal(bridgeBusy.ready, true)
  assert.equal(bridgeRestartReady({ pending: false }), false)
  assert.equal(forceFromBody({}), false)
  assert.equal(forceFromBody({ force: true }), true)
  assert.equal(restartCommand('C:\\repo', { force: true }).args.at(-1), '-Force')
  console.log('assert pass pending restart ready only when idle, force ready at once')
})

test('busy count follows agentWorkPending and skips standby', async () => {
  function agent() {
    return {
      ready: true,
      turn: null,
      pending: new Map(),
      permissionWait: new Map(),
      planWait: new Map(),
      proc: { killed: false, kill() { this.killed = true } },
      setAskWriteShell() {},
    }
  }
  const pool = createAgentPool({ createAgent: agent })
  await pool.agentFor('idle')
  const turning = await pool.agentFor('turn')
  turning.turn = { sessionId: 'turn' }
  await pool.agentFor('queue')
  const acp = await pool.agentFor('acp')
  acp.pending.set(1, {})
  const perm = await pool.agentFor('perm')
  perm.permissionWait.set(2, {})
  const plan = await pool.agentFor('plan')
  plan.planWait.set(3, {})
  await pool.agentFor('depth')
  pool.standbyAgent().turn = { sessionId: 'catalog' }

  const isBusy = (id, row) => agentWorkPending(row, {
    waiting: id === 'queue' ? 1 : 0,
    turnDepth: id === 'depth' ? 1 : 0,
  })
  assert.equal(pool.busyCount(isBusy), 6)
  const entries = [
    { id: '', agent: pool.standbyAgent(), standby: true },
    { id: 'idle', agent: pool.get('idle'), standby: false },
    { id: 'turn', agent: pool.get('turn'), standby: false },
  ]
  assert.equal(countBusySessions(entries, isBusy), 1)
  assert.equal(agentWorkPending(pool.get('idle')), false)
  assert.equal(agentWorkPending(pool.standbyAgent()), true)
  console.log('assert pass busy count follows agentWorkPending and skips standby')
})

test('one ready does not replace, two readies five seconds apart do, and an early stop keeps the request', () => {
  const first = nextRestartStep({
    pending: true, ready: true, force: false, readyAt: null, now: 1_000, startedAt: 0,
  })
  assert.equal(first.action, 'wait')
  assert.equal(first.readyAt, 1_000)

  const dropped = nextRestartStep({
    pending: true, ready: false, force: false, readyAt: first.readyAt, now: 3_000, startedAt: 0,
  })
  assert.equal(dropped.action, 'wait')
  assert.equal(dropped.readyAt, null)
  assert.notEqual(dropped.action, 'replace')

  const again = nextRestartStep({
    pending: true, ready: true, force: false, readyAt: null, now: 4_000, startedAt: 0,
  })
  const tooSoon = nextRestartStep({
    pending: true, ready: true, force: false, readyAt: again.readyAt, now: 8_999, startedAt: 0,
  })
  assert.equal(tooSoon.action, 'wait')
  const due = nextRestartStep({
    pending: true, ready: true, force: false, readyAt: again.readyAt, now: 9_000, startedAt: 0,
  })
  assert.equal(due.action, 'replace')
  assert.equal(due.phase, 'replacing')

  const early = nextRestartStep({
    pending: true, ready: false, force: false, readyAt: null, now: 50_000, startedAt: 0,
  })
  assert.equal(early.action, 'wait')
  assert.equal(early.phase, 'waiting')

  const cancelled = nextRestartStep({
    pending: false, ready: false, force: false, now: 10_000, startedAt: 0,
  })
  assert.equal(cancelled.action, 'cancel')
  assert.equal(cancelled.phase, 'cancelled')
  console.log('assert pass two ready observations five seconds apart replace')
})

test('force replaces after 20 seconds even while work remains, and the safe path does not', () => {
  const early = nextRestartStep({
    pending: true, ready: true, force: true, now: 19_999, startedAt: 0,
  })
  assert.equal(early.action, 'wait')
  const due = nextRestartStep({
    pending: true, ready: false, force: true, now: 20_000, startedAt: 0,
  })
  assert.equal(due.action, 'replace')
  const safe = nextRestartStep({
    pending: true, ready: true, force: false, readyAt: null, now: 20_000, startedAt: 0,
  })
  assert.equal(safe.action, 'wait')
  assert.equal(safe.readyAt, 20_000)
  console.log('assert pass force waits 20 seconds and the safe path does not')
})

test('the replacer entry point leaves a busy restart waiting and replaces two readies', () => {
  const file = path.join(os.tmpdir(), `grok-restart-step-${process.pid}.json`)
  const script = path.join(here, 'restart-step.mjs')
  function run(input) {
    fs.writeFileSync(file, JSON.stringify(input))
    const ran = spawnSync(process.execPath, [script, file], { encoding: 'utf8' })
    assert.equal(ran.status, 0, ran.stderr)
    return JSON.parse(ran.stdout)
  }
  try {
    const health = {
      ok: true,
      restart: { pending: true, force: false, busyCount: 1, ready: false },
    }
    const waiting = run({
      health, requestText: '{"force":false}', portFree: false, readyAt: null, now: 1000, startedAt: 0,
    })
    assert.equal(waiting.action, 'wait')
    assert.equal(waiting.phase, 'waiting')
    assert.equal(waiting.busyCount, 1)

    const marked = run({
      health: { ok: true, restart: { pending: true, force: false, busyCount: 0, ready: true } },
      requestText: '{"force":false}',
      portFree: false,
      readyAt: null,
      now: 5000,
      startedAt: 0,
    })
    assert.equal(marked.action, 'wait')
    const replaced = run({
      health: { ok: true, restart: { pending: true, force: false, busyCount: 0, ready: true } },
      requestText: '{"force":false}',
      portFree: false,
      readyAt: marked.readyAt,
      now: 5000 + 5000,
      startedAt: 0,
    })
    assert.equal(replaced.action, 'replace')
  } finally {
    fs.rmSync(file, { force: true })
  }
  console.log('assert pass replacer entry point waits and then replaces')
})

test('rearm starts only while the request remains and the task is not running', () => {
  assert.deepEqual(rearmDecision({ requestText: null, taskAlreadyRunning: false }), { start: false, force: false })
  assert.deepEqual(
    rearmDecision({ requestText: '{"force":false}', taskAlreadyRunning: true }),
    { start: false, force: false },
  )
  assert.deepEqual(
    rearmDecision({ requestText: '{"force":true}', taskAlreadyRunning: false }),
    { start: true, force: true },
  )
  const legacyBusy = restartObservation({
    health: { ok: true },
    requestText: '{"force":false}',
    portFree: false,
    workingCount: 2,
  })
  assert.equal(legacyBusy.force, false)
  assert.equal(legacyBusy.pending, true)
  assert.equal(legacyBusy.ready, false)
  const legacyIdle = restartObservation({
    health: { ok: true },
    requestText: '{"force":false}',
    portFree: false,
    workingCount: 0,
  })
  assert.equal(legacyIdle.ready, true)
  assert.equal(legacyIdle.force, false)
  const legacyUnknown = nextRestartStep({
    ...restartObservation({ health: { ok: true }, requestText: '{"force":false}', workingCount: null }),
    now: 20_000,
    startedAt: 0,
  })
  assert.equal(legacyUnknown.action, 'wait')
  const down = nextRestartStep({
    ...restartObservation({ health: null, requestText: '{"force":false}', portFree: true }),
    now: 0,
    startedAt: 0,
  })
  assert.equal(down.action, 'replace')
  console.log('assert pass rearm and a down bridge with a free port')
})

test('health keeps the restart view and other routes still answer while a request is pending', async () => {
  const restart = healthRestart({ requestText: '{"force":false}', busyCount: 1 })
  const req = { method: 'GET', url: '/health', headers: { host: 'localhost' } }
  const res = {
    status: 0,
    body: '',
    writeHead(status) { this.status = status },
    end(body) { this.body = body ?? '' },
  }
  await handleHttp(req, res, {
    json(response, status, body) {
      response.writeHead(status)
      response.end(JSON.stringify(body))
    },
    requireAuth: () => true,
    pool: { readyAgent: () => ({ ready: true }) },
    restartStatus: () => restart,
    GROK_BIN: 'grok',
    GROK_HOME: 'home',
    HOST: '0.0.0.0',
    PORT: 8787,
    BOOTED_AT: 't0',
  })
  const body = JSON.parse(res.body)
  assert.equal(res.status, 200)
  assert.equal(body.restart.pending, true)
  assert.equal(body.restart.force, false)
  assert.equal(body.restart.busyCount, 1)
  assert.equal(body.restart.ready, false)

  const projects = {
    status: 0,
    body: '',
    writeHead(status) { this.status = status },
    end(body) { this.body = body ?? '' },
  }
  await handleHttp(
    { method: 'GET', url: '/api/projects', headers: { host: 'localhost' } },
    projects,
    {
      json(response, status, body) {
        response.writeHead(status)
        response.end(JSON.stringify(body))
      },
      requireAuth: () => true,
      restartStatus: () => restart,
      listProjects: async () => [{ name: 'demo' }],
    },
  )
  assert.equal(projects.status, 200)
  assert.equal(JSON.parse(projects.body).projects[0].name, 'demo')
  console.log('assert pass health restart view while other routes stay open')
})

test('the waiter script uses the step entry and the task limit is 24 hours', () => {
  const apply = fs.readFileSync(path.join(here, '..', 'scripts', 'apply-bridge-restart.ps1'), 'utf8')
  const schedule = fs.readFileSync(path.join(here, '..', 'scripts', 'restart-bridge.ps1'), 'utf8')
  assert.match(apply, /restart-step\.mjs/)
  assert.match(apply, /phase = 'cancelled'/)
  assert.match(apply, /waiter ended before ready/)
  assert.doesNotMatch(apply, /Remove-Item[^\n]*restart\.request\.json/)
  assert.match(schedule, /New-TimeSpan -Hours 24/)
  assert.match(schedule, /\[switch\]\$Force/)
  assert.match(schedule, /force = \[bool\]\$Force/)
  console.log('assert pass waiter script uses the step entry and the 24 hour limit')
})
