import assert from 'node:assert/strict'
import test from 'node:test'
import { createSessionLanes, queueLeft } from './lanes.mjs'

test('a busy session stores its own follow-up and leaves another session idle', () => {
  const lanes = createSessionLanes()
  lanes.lane('session-a').turnDepth = 1
  const waiting = lanes.classify('session-a', { immediate: false, text: 'more for A' })
  const other = lanes.classify('session-b', { immediate: false, text: 'start B' })
  assert.equal(waiting.store, true)
  assert.equal(waiting.cancel, false)
  assert.equal(other.store, false)
  assert.equal(other.cancel, false)
  assert.equal(lanes.lane('session-b').turnDepth, 0)
})

test('each session lists only its own waiting text and ids do not collide', () => {
  const lanes = createSessionLanes()
  const a = lanes.lane('session-a')
  const b = lanes.lane('session-b')
  a.waitQueue.append('first A', { sessionId: 'session-a' })
  b.waitQueue.append('first B', { sessionId: 'session-b' })
  a.waitQueue.append('second A', { sessionId: 'session-a' })
  assert.deepEqual(a.waitQueue.list().map((item) => item.text), ['first A', 'second A'])
  assert.deepEqual(b.waitQueue.list().map((item) => item.text), ['first B'])
  const ids = [...a.waitQueue.list(), ...b.waitQueue.list()].map((item) => item.id)
  assert.equal(new Set(ids).size, ids.length)
})

test('edit and discard find the text when the phone sends only the id', () => {
  const lanes = createSessionLanes()
  lanes.lane('session-a').waitQueue.append('keep', { sessionId: 'session-a' })
  lanes.lane('session-b').waitQueue.append('edit me', { sessionId: 'session-b' })
  const id = lanes.lane('session-b').waitQueue.list()[0].id
  const edited = lanes.edit('', id, 'edited')
  assert.equal(edited.sessionId, 'session-b')
  assert.equal(edited.items[0].text, 'edited')
  assert.deepEqual(lanes.lane('session-a').waitQueue.list().map((item) => item.text), ['keep'])
  const gone = lanes.discard(undefined, id)
  assert.equal(gone.sessionId, 'session-b')
  assert.deepEqual(gone.items, [])
  assert.equal(lanes.lane('session-a').waitQueue.list()[0].text, 'keep')
})

test('taking one waiting text leaves the other session and the rest of the queue', () => {
  const lanes = createSessionLanes()
  lanes.lane('session-a').waitQueue.append('stay', { sessionId: 'session-a' })
  lanes.lane('session-b').waitQueue.append('now', { sessionId: 'session-b', cwd: 'C:\\work' })
  lanes.lane('session-b').waitQueue.append('later', { sessionId: 'session-b' })
  const id = lanes.lane('session-b').waitQueue.list()[0].id
  const taken = lanes.take('session-b', id)
  assert.equal(taken.item.text, 'now')
  assert.equal(taken.item.cwd, 'C:\\work')
  assert.deepEqual(taken.items.map((item) => item.text), ['later'])
  assert.equal(lanes.lane('session-a').waitQueue.list()[0].text, 'stay')
  assert.equal(lanes.take('session-b', id), null)
  assert.deepEqual(lanes.snapshot('session-b').items.map((item) => item.text), ['later'])
  assert.deepEqual(lanes.snapshot('missing'), { rev: 0, items: [] })
})

test('cancelling one session does not move the other session epoch', () => {
  const lanes = createSessionLanes()
  lanes.lane('session-a').queueEpoch = 4
  assert.equal(lanes.lane('session-b').queueEpoch, 0)
  const now = lanes.classify('session-a', { immediate: true, text: 'now' })
  assert.equal(now.store, false)
  assert.equal(now.cancel, true)
  assert.equal(lanes.classify('session-b', { immediate: true, text: 'now B' }).cancel, true)
})

test('queueLeft counts texts still waiting after a turn', () => {
  assert.equal(queueLeft([]), 0)
  assert.equal(queueLeft(null), 0)
  assert.equal(queueLeft([{ id: '1' }, { id: '2' }]), 2)
})
