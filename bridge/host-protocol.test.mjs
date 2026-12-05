import assert from 'node:assert/strict'
import test from 'node:test'
import {
  commandFrame,
  createFrameParser,
  encodeFrame,
  eventFrame,
  isStatus,
  okFrame,
} from './host-protocol.mjs'

test('ndjson frames round-trip a command, a status, and an event', () => {
  const seen = []
  const parse = createFrameParser((frame) => seen.push(frame))
  const status = okFrame(1, {
    op: 'status',
    protocol: 1,
    busyCount: 1,
    busySessionIds: ['live'],
    queues: { live: [{ id: 'q', text: 'next' }] },
    pendingPlans: [{ acpId: 'p1' }],
    permissionPending: [{ acpId: 'a1' }],
    modelState: { currentModelId: 'grok-4' },
  })
  parse(encodeFrame(commandFrame(1, 'status')))
  parse(encodeFrame(status).slice(0, 8))
  parse(encodeFrame(status).slice(8))
  parse(encodeFrame(eventFrame({ type: 'turn_end', sessionId: 'live' })))
  assert.equal(seen[0].op, 'status')
  assert.equal(seen[0].id, 1)
  assert.equal(isStatus(seen[1].result), true)
  assert.equal(seen[1].result.busyCount, 1)
  assert.equal(seen[1].result.queues.live[0].text, 'next')
  assert.equal(seen[2].event, 'phone')
  assert.equal(seen[2].msg.type, 'turn_end')
  console.log('assert pass ndjson frames round-trip')
})
