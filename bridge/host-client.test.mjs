import assert from 'node:assert/strict'
import test from 'node:test'
import { createHostClient } from './host-client.mjs'
import { serveHost } from './host.mjs'
import { commandFrame, createFrameParser, encodeFrame } from './host-protocol.mjs'
import net from 'node:net'

test('a closed host port starts the task once and does not spawn grok', async () => {
  let starts = 0
  let spawned = 0
  const client = createHostClient({
    startTask() { starts += 1 },
    connect() { return Promise.reject(new Error('ECONNREFUSED')) },
    createAgent() { spawned += 1 },
  })
  await assert.rejects(() => client.request('status'))
  assert.equal(starts, 1)
  assert.equal(spawned, 0)
  assert.equal(client.asked(), true)
  console.log('assert pass closed port does not spawn grok')
})

test('overlapping requests keep the one primary socket', async () => {
  const running = await serveHost()
  let connects = 0
  const client = createHostClient({
    connect() {
      connects += 1
      return connect(running.port)
    },
  })
  const [first, second] = await Promise.all([
    client.request('status'),
    client.request('status'),
  ])
  assert.equal(connects, 1)
  assert.equal(first.op, 'status')
  assert.equal(second.op, 'status')
  await assert.rejects(() => client.request('nope'), /unknown op/)
  client.close()
  running.close()
  console.log('assert pass one host socket stays primary')
})

test('the host rejects a second client until the first ends', async () => {
  const running = await serveHost()
  const first = await connect(running.port)
  const second = await connect(running.port)
  second.write(encodeFrame(commandFrame(3, 'prompt', { sessionId: 'x', text: 'no' })))
  const reply = await readFrame(second)
  assert.equal(reply.ok, false)
  assert.match(reply.error, /client/)
  first.end()
  await once(first, 'close')
  const third = await connect(running.port)
  third.write(encodeFrame(commandFrame(7, 'status')))
  const status = await readFrame(third)
  assert.equal(status.ok, true)
  assert.equal(status.result.op, 'status')
  third.end()
  running.close()
  console.log('assert pass second host client is rejected')
})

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

function once(socket, event) {
  return new Promise((resolve) => socket.once(event, resolve))
}
