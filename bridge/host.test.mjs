import assert from 'node:assert/strict'
import { spawn, spawnSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import net from 'node:net'
import { fileURLToPath } from 'node:url'
import test from 'node:test'
import { serveHost } from './host.mjs'
import { commandFrame, createFrameParser, encodeFrame } from './host-protocol.mjs'

const BRIDGE_DIR = path.dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = path.dirname(BRIDGE_DIR)

test('a prompt event and busyCount come from the host work rule', async () => {
  const running = await serveHost()
  const socket = await connect(running.port)
  socket.write(encodeFrame(commandFrame(1, 'prompt', { sessionId: 'live', text: 'go' })))
  const frames = await readFrames(socket, 2)
  const reply = frames.find((frame) => frame.id === 1)
  const event = frames.find((frame) => frame.event === 'phone')
  assert.equal(reply.ok, true)
  assert.ok(reply.result.busyCount >= 1)
  assert.equal(event.msg.type, 'turn_start')
  socket.end()
  running.close()
  console.log('assert pass host prompt uses agentWorkPending')
})

test('a dropped client leaves the queue, the plan, and the child alive', async () => {
  const running = await serveHost()
  const first = await connect(running.port)
  first.write(encodeFrame(commandFrame(1, 'arm')))
  const armed = await readFrame(first)
  assert.equal(armed.ok, true)
  const childPid = armed.result.pid
  first.write(encodeFrame(commandFrame(2, 'queue', { sessionId: 'live', text: 'later' })))
  await readFrame(first)
  first.write(encodeFrame(commandFrame(3, 'plan', { sessionId: 'live', acpId: 'plan-1', planContent: 'ship it' })))
  await readFrame(first)
  first.end()
  await exited(spawn(process.execPath, ['-e', `
    const net = require('net')
    const socket = net.connect(${running.port}, '127.0.0.1', () => socket.end())
    socket.on('close', () => process.exit(0))
  `], { stdio: 'ignore' }))
  assert.equal(alive(childPid), true)
  const again = await connect(running.port)
  again.write(encodeFrame(commandFrame(4, 'status')))
  const status = await readFrame(again)
  assert.ok(status.result.busyCount > 0)
  assert.equal(status.result.queues.live[0].text, 'later')
  assert.equal(status.result.pendingPlans[0].acpId, 'plan-1')
  assert.equal(status.result.pendingPlans[0].planContent, 'ship it')
  assert.equal(status.result.permissionPending[0].acpId, 'plan-1')
  assert.ok('modelState' in status.result)
  again.end()
  running.close()
  console.log('assert pass host keeps work after the client parent exits')
})

test('status while the bridge is connected keeps a busy host from restarting early', async () => {
  const running = await serveHost()
  const bridge = await connect(running.port)
  bridge.write(encodeFrame(commandFrame(1, 'arm')))
  await readFrame(bridge)
  const side = await connect(running.port)
  side.write(encodeFrame(commandFrame(2, 'status')))
  const status = await readFrame(side)
  assert.equal(status.ok, true)
  assert.ok(status.result.busyCount > 0)
  const early = hostRestartStep({
    pending: true,
    force: true,
    busyCount: status.result.busyCount,
    healthUp: true,
    portFree: false,
    readyAt: null,
    now: 1000,
    startedAt: 0,
  })
  assert.equal(early.action, 'wait')
  const working = hostRestartStep({
    pending: true,
    force: false,
    busyCount: status.result.busyCount,
    healthUp: true,
    portFree: false,
    readyAt: null,
    now: 1000,
    startedAt: 0,
  })
  assert.equal(working.action, 'wait')
  bridge.write(encodeFrame(commandFrame(3, 'status')))
  const still = await readFrame(bridge)
  assert.equal(still.ok, true)
  bridge.end()
  side.end()
  running.close()
  console.log('assert pass connected bridge still reports busyCount to the host waiter')
})

test('a failed host status stays wait while host.mjs is the listener', async () => {
  const apply = fs.readFileSync(path.join(REPO_ROOT, 'scripts', 'apply-host-restart.ps1'), 'utf8')
  assert.match(apply, /Get-HostListenerPids -Port 8788/)
  assert.doesNotMatch(apply, /Get-BridgeListenerPids/)
  const hostLine = 'C:\\Program Files\\nodejs\\node.exe C:\\bridge\\host.mjs'
  const seenByHost = spawnSync(process.execPath, [path.join(BRIDGE_DIR, 'listener-pids.mjs'), '--match', hostLine, 'host.mjs'], { encoding: 'utf8' })
  const seenByBridge = spawnSync(process.execPath, [path.join(BRIDGE_DIR, 'listener-pids.mjs'), '--match', hostLine, 'server.mjs'], { encoding: 'utf8' })
  assert.equal(seenByHost.status, 0, seenByHost.stderr)
  assert.notEqual(seenByBridge.status, 0)
  const closed = await closedPort()
  const status = spawnSync(process.execPath, [path.join(BRIDGE_DIR, 'host-status.mjs'), String(closed)], { encoding: 'utf8', timeout: 7000 })
  const healthUp = status.status === 0 && Boolean(String(status.stdout || '').trim())
  const portFree = seenByHost.status !== 0
  assert.equal(healthUp, false)
  assert.equal(portFree, false)
  const held = hostRestartStep({
    pending: true,
    force: true,
    busyCount: null,
    healthUp,
    portFree,
    readyAt: null,
    now: 1000,
    startedAt: 0,
  })
  assert.equal(held.action, 'wait')
  const mistaken = hostRestartStep({
    pending: true,
    force: true,
    busyCount: null,
    healthUp,
    portFree: seenByBridge.status !== 0,
    readyAt: null,
    now: 1000,
    startedAt: 0,
  })
  assert.equal(mistaken.action, 'replace')
  console.log('assert pass failed host status stays wait while host.mjs is the listener')
})

function closedPort() {
  return new Promise((resolve, reject) => {
    const probe = net.createServer()
    probe.once('error', reject)
    probe.listen(0, '127.0.0.1', () => {
      const { port } = probe.address()
      probe.close(() => resolve(port))
    })
  })
}

function hostRestartStep(input) {
  const file = path.join(os.tmpdir(), `host-step-${process.pid}-${Date.now()}-${Math.random().toString(16).slice(2)}.json`)
  fs.writeFileSync(file, JSON.stringify(input))
  const ran = spawnSync(process.execPath, [path.join(BRIDGE_DIR, 'host-restart-step.mjs'), file], { encoding: 'utf8' })
  fs.rmSync(file, { force: true })
  assert.equal(ran.status, 0, ran.stderr)
  return JSON.parse(ran.stdout)
}

function connect(port) {
  return new Promise((resolve, reject) => {
    const socket = net.connect({ host: '127.0.0.1', port }, () => resolve(socket))
    socket.once('error', reject)
  })
}

function readFrame(socket) {
  return new Promise((resolve, reject) => {
    const parse = createFrameParser((frame) => resolve(frame))
    socket.on('data', (chunk) => {
      try { parse(chunk) } catch (err) { reject(err) }
    })
    socket.once('error', reject)
  })
}

function readFrames(socket, count) {
  return new Promise((resolve, reject) => {
    const seen = []
    const parse = createFrameParser((frame) => {
      seen.push(frame)
      if (seen.length >= count) resolve(seen)
    })
    socket.on('data', (chunk) => {
      try { parse(chunk) } catch (err) { reject(err) }
    })
    socket.once('error', reject)
  })
}

function exited(child) {
  return new Promise((resolve, reject) => {
    child.once('exit', (code) => resolve(code))
    child.once('error', reject)
  })
}

function alive(pid) {
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}
