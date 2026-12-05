#!/usr/bin/env node
/**
 * Phone-agent host. Listens on 127.0.0.1:8788.
 * The bridge is the only client. This process owns the grok children.
 */
import net from 'node:net'
import { spawn } from 'node:child_process'
import { pathToFileURL } from 'node:url'
import { createSessionLanes } from './lanes.mjs'
import { agentWorkPending, createAgentPool } from './pool.mjs'
import { modelStateOf } from './config.mjs'
import {
  HOST_PROTOCOL,
  createFrameParser,
  encodeFrame,
  errorFrame,
  eventFrame,
  okFrame,
} from './host-protocol.mjs'

import { loadLocalConfig } from './local-config.mjs'

export const HOST_PORT = loadLocalConfig().hostPort

function blankAgent() {
  const agent = {
    ready: true,
    turn: null,
    pending: new Map(),
    permissionWait: new Map(),
    planWait: new Map(),
    capabilities: null,
    loaded: null,
    boundSession: '',
    leader: false,
    bootId: 1,
    proc: null,
    listeners: new Set(),
    onUpdate(fn) {
      agent.listeners.add(fn)
      return () => agent.listeners.delete(fn)
    },
    emit(msg) {
      for (const fn of agent.listeners) fn(msg)
    },
    async ensure() {},
    async newSession(cwd) { return { sessionId: 'new', cwd } },
    async loadSession() {},
    async prompt(sessionId) {
      agent.emit({ type: 'turn_start', sessionId })
      return { stopReason: 'end_turn' }
    },
    async cancel() { return 'cancelled' },
    async stopTurn() { return 'cancelled' },
    takeStop() { return false },
    request() { return {} },
    setAskWriteShell() {},
    answerPermission(acpId) {
      if (!agent.permissionWait.has(acpId)) return false
      agent.permissionWait.delete(acpId)
      return true
    },
    answerPlan(acpId) {
      if (!agent.planWait.has(acpId)) return false
      agent.planWait.delete(acpId)
      return true
    },
  }
  return agent
}

function defaultSpawn() {
  return spawn(process.execPath, ['-e', 'setTimeout(() => {}, 60000)'], {
    stdio: 'ignore',
    windowsHide: true,
  })
}

export function createHostState({ createAgent, spawnChild } = {}) {
  const lanes = createSessionLanes()
  const listeners = new Set()
  const held = new Set()
  function emit(msg) {
    const frame = eventFrame(msg)
    for (const fn of listeners) fn(frame)
  }
  const pool = createAgentPool({
    createAgent: () => {
      const agent = (createAgent || blankAgent)()
      if (typeof agent.onUpdate === 'function') agent.onUpdate((msg) => emit(msg))
      return agent
    },
  })
  pool.ensureStandby()

  function sessionBusy(id, agent) {
    const row = lanes.lane(id)
    return agentWorkPending(agent, {
      turnDepth: row.turnDepth,
      waiting: row.waitQueue.list().length,
    })
  }

  function snapshot() {
    const busySessionIds = []
    const queues = {}
    const permissionPending = []
    for (const [id, agent] of pool.boundEntries()) {
      if (sessionBusy(id, agent)) busySessionIds.push(id)
      const items = lanes.snapshot(id).items
      if (items.length) queues[id] = items
      for (const acpId of agent.permissionWait?.keys?.() || []) {
        permissionPending.push({ acpId, sessionId: id })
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
      modelState: modelStateOf(pool.readyAgent()?.capabilities) || null,
    }
  }

  function remember(child) {
    if (child?.pid) held.add(child.pid)
    child?.on?.('exit', () => held.delete(child.pid))
    return child
  }

  async function handle(frame) {
    const id = frame?.id
    if (frame?.op === 'status') return okFrame(id, snapshot())
    if (frame?.op === 'arm') {
      const child = remember((spawnChild || defaultSpawn)())
      const agent = await pool.agentFor('held')
      agent.turn = { sessionId: 'held' }
      agent.proc = child
      return okFrame(id, { pid: child.pid })
    }
    if (frame?.op === 'queue') {
      const sessionId = String(frame.sessionId || '')
      await pool.agentFor(sessionId)
      lanes.lane(sessionId).waitQueue.append(String(frame.text || ''), { sessionId })
      return okFrame(id, snapshot())
    }
    if (frame?.op === 'plan') {
      const sessionId = String(frame.sessionId || '')
      const agent = await pool.agentFor(sessionId)
      if (!agent.planWait) agent.planWait = new Map()
      if (!agent.permissionWait) agent.permissionWait = new Map()
      agent.planWait.set(frame.acpId, {
        method: 'x.ai/exit_plan_mode',
        sessionId,
        planContent: frame.planContent || 'plan',
      })
      agent.permissionWait.set(frame.acpId, { sessionId })
      return okFrame(id, snapshot())
    }
    if (frame?.op === 'prompt') {
      const sessionId = String(frame.sessionId || '')
      const agent = await pool.agentFor(sessionId)
      agent.turn = { sessionId }
      if (typeof agent.prompt === 'function') await agent.prompt(sessionId, frame.text, frame.cwd)
      else emit({ type: 'turn_start', sessionId })
      return okFrame(id, snapshot())
    }
    return errorFrame(id, `unknown op ${frame?.op}`)
  }

  return {
    pool,
    lanes,
    sessionBusy,
    snapshot,
    handle,
    listen(fn) {
      listeners.add(fn)
      return () => listeners.delete(fn)
    },
    held: () => [...held],
    release() {
      for (const pid of held) {
        try { process.kill(pid) } catch { /* already gone */ }
      }
      held.clear()
    },
  }
}

function writeFrame(socket, frame) {
  if (!socket.destroyed) socket.write(encodeFrame(frame))
}

/** Primary client stays. A second socket may ask for status and then closes. */
export function bindHostConnection(socket, current, onFrame) {
  const send = (reply) => writeFrame(socket, reply)
  if (current.socket && !current.socket.destroyed) {
    const side = createFrameParser((frame) => {
      if (frame?.op !== 'status') {
        socket.end(encodeFrame(errorFrame(frame?.id, 'host has a client')))
        return
      }
      Promise.resolve(onFrame(frame, send)).catch((err) => {
        socket.end(encodeFrame(errorFrame(frame?.id, err.message)))
      })
    })
    socket.on('data', (chunk) => {
      try { side(chunk) } catch (err) {
        socket.end(encodeFrame(errorFrame(null, err.message)))
      }
    })
    socket.on('error', () => {})
    return () => {}
  }
  current.socket = socket
  const parse = createFrameParser((frame) => {
    Promise.resolve(onFrame(frame, send)).catch((err) => {
      send(errorFrame(frame?.id, err.message))
    })
  })
  socket.on('data', (chunk) => {
    try { parse(chunk) } catch (err) {
      send(errorFrame(null, err.message))
    }
  })
  const drop = () => { if (current.socket === socket) current.socket = null }
  socket.on('close', drop)
  socket.on('error', drop)
  return drop
}

export function listenNdjson(port, onFrame) {
  const current = { socket: null }
  const server = net.createServer((socket) => {
    bindHostConnection(socket, current, onFrame)
  })
  server.listen(port, '127.0.0.1')
  return {
    emit(frame) {
      const socket = current.socket
      if (socket && !socket.destroyed) socket.write(encodeFrame(frame))
    },
    close() { server.close() },
  }
}

export function serveHost({ port = 0, state } = {}) {
  const host = state || createHostState()
  const current = { socket: null }
  const server = net.createServer((socket) => {
    const stopListen = host.listen((frame) => writeFrame(socket, frame))
    bindHostConnection(socket, current, async (frame, reply) => {
      reply(await host.handle(frame))
    })
    socket.on('close', stopListen)
  })
  return new Promise((resolve, reject) => {
    server.once('error', reject)
    server.listen(port, '127.0.0.1', () => {
      resolve({
        port: server.address().port,
        host,
        close() {
          server.close()
          host.release()
        },
      })
    })
  })
}

const startedDirectly = process.argv[1]
  && import.meta.url === pathToFileURL(process.argv[1]).href
if (startedDirectly) {
  process.env.GROK_PHONE_ROLE = 'host'
  // server.mjs imports this file. Awaiting that import here never finishes,
  // Node exits, and nothing listens on 8788.
  setImmediate(() => {
    import('./server.mjs').catch((err) => {
      console.error(err)
      process.exit(1)
    })
  })
}
