import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import {
  ACP_REQUEST_TIMEOUT_MS,
  promptRequestTimeoutMs,
  acpTimeoutError,
  appendJournal,
  exitFields,
  journalFields,
  rotationPlan,
  stopNotice,
  watchAgentExit,
  writeStderr,
} from './diag.mjs'
import { spawn } from 'node:child_process'

test('short requests time out and a prompt waits for the process', () => {
  assert.equal(ACP_REQUEST_TIMEOUT_MS, 120_000)
  assert.equal(promptRequestTimeoutMs(), 0)
  const err = acpTimeoutError('session/load')
  assert.match(err.message, /ACP timeout session\/load/)
})

test('killed stop says the desktop window keeps running', () => {
  const killed = stopNotice('killed')
  assert.match(killed, /desktop window/i)
  assert.match(killed, /still running/i)
  const cancelled = stopNotice('cancelled')
  assert.equal(cancelled, '')
  assert.doesNotMatch(cancelled, /still running/i)
  assert.doesNotMatch(JSON.stringify(journalFields({ pid: 7, event: 'exit', code: 0, stop: 'cancelled' })), /killed/)
})

test('exit writer records pid, exit, and cancelled or killed', { timeout: 10_000 }, async () => {
  const killed = exitFields({ pid: 9, code: null, signal: 'SIGTERM', stop: 'killed' })
  assert.equal(killed.pid, 9)
  assert.equal(killed.event, 'exit')
  assert.equal(killed.exit, null)
  assert.equal(killed.stop, 'killed')
  const cancelled = exitFields({ pid: 9, code: 0, stop: 'cancelled' })
  assert.equal(cancelled.pid, 9)
  assert.equal(cancelled.exit, 0)
  assert.equal(cancelled.stop, 'cancelled')
  assert.doesNotMatch(JSON.stringify(cancelled), /killed/)
  const signalled = exitFields({ pid: 3, code: null, signal: 'SIGTERM' })
  assert.equal(signalled.stop, 'killed')
  assert.ok(Object.hasOwn(signalled, 'exit'))

  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-exit-'))
  const file = path.join(dir, 'bridge.jsonl')
  const proc = spawn(process.execPath, ['-e', 'setTimeout(() => {}, 30000)'], { stdio: 'ignore', windowsHide: true })
  proc.stopHow = 'killed'
  watchAgentExit(proc, file, (child) => child.stopHow || '')
  const exited = new Promise((resolve) => proc.once('exit', resolve))
  proc.kill()
  await exited
  const line = fs.readFileSync(file, 'utf8').trim().split('\n').map((row) => JSON.parse(row)).at(-1)
  assert.equal(line.pid, proc.pid)
  assert.equal(line.event, 'exit')
  assert.ok(Object.hasOwn(line, 'exit'))
  assert.equal(line.stop, 'killed')
  assert.doesNotMatch(JSON.stringify(exitFields({ pid: proc.pid, code: 0, stop: 'cancelled' })), /"stop":"killed"/)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('journal keeps pid, exit, and cancelled or killed', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-diag-'))
  const file = path.join(dir, 'bridge.jsonl')
  appendJournal(file, { pid: 42, event: 'start' })
  appendJournal(file, { pid: 42, event: 'exit', code: 1, stop: 'killed' })
  const lines = fs.readFileSync(file, 'utf8').trim().split('\n').map((line) => JSON.parse(line))
  assert.equal(lines[0].pid, 42)
  assert.equal(lines[0].event, 'start')
  assert.equal(lines[1].pid, 42)
  assert.equal(lines[1].exit, 1)
  assert.equal(lines[1].stop, 'killed')
  const again = fs.readFileSync(file, 'utf8')
  appendJournal(file, { pid: 42, event: 'exit', code: 0, stop: 'cancelled' })
  const after = fs.readFileSync(file, 'utf8')
  assert.ok(after.startsWith(again))
  assert.match(after, /"stop":"cancelled"/)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('stderr rotates once the file would pass the cap', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-err-'))
  const file = path.join(dir, 'bridge.err.log')
  assert.equal(rotationPlan(10, 5, 20), 'append')
  assert.equal(rotationPlan(18, 5, 20), 'rotate')
  assert.equal(writeStderr(file, 'aaaa', 8), 'append')
  assert.equal(writeStderr(file, 'bbbbbbbb', 8), 'rotate')
  assert.equal(fs.readFileSync(file, 'utf8'), 'bbbbbbbb\n')
  assert.equal(fs.readFileSync(`${file}.1`, 'utf8'), 'aaaa\n')
  fs.rmSync(dir, { recursive: true, force: true })
})
