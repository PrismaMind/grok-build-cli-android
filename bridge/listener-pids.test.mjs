import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import test from 'node:test'
import { grokPidsToKill } from './listener-pids.mjs'

const here = path.dirname(fileURLToPath(import.meta.url))

test('a host grok child is not killed with the bridge listener', () => {
  const killed = grokPidsToKill({
    listenerPid: 10,
    processes: [
      { pid: 11, parentPid: 10, name: 'grok.exe' },
      { pid: 21, parentPid: 20, name: 'grok.exe' },
      { pid: 12, parentPid: 10, name: 'node.exe' },
    ],
  })
  assert.deepEqual(killed, [11])
  console.log('assert pass host grok child stays out of the bridge kill list')
})

test('the host listener predicate matches host.mjs and not the bridge server', () => {
  const cli = path.join(here, 'listener-pids.mjs')
  const host = spawnSync(process.execPath, [cli, '--match', 'C:\\Program Files\\nodejs\\node.exe C:\\bridge\\host.mjs', 'host.mjs'], { encoding: 'utf8' })
  const bridge = spawnSync(process.execPath, [cli, '--match', 'C:\\Program Files\\nodejs\\node.exe C:\\bridge\\server.mjs', 'host.mjs'], { encoding: 'utf8' })
  const server = spawnSync(process.execPath, [cli, '--match', 'C:\\Program Files\\nodejs\\node.exe C:\\bridge\\server.mjs', 'server.mjs'], { encoding: 'utf8' })
  assert.equal(host.status, 0)
  assert.notEqual(bridge.status, 0)
  assert.equal(server.status, 0)
  console.log('assert pass host.mjs is the host listener and server.mjs is not')
})
