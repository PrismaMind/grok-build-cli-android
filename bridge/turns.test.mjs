import { test } from 'node:test'
import assert from 'node:assert/strict'
import { createTurnLane } from './turns.mjs'

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

test('send now cancels the running turn and only the new text runs', async () => {
  const lane = createTurnLane()
  const first = deferred()
  let cancels = 0
  const firstJob = lane.submit({
    run: () => first.promise,
  })
  const secondJob = lane.submit({
    immediate: true,
    cancel: () => {
      cancels += 1
      first.resolve('old')
    },
    run: async () => 'new',
  })
  assert.equal((await firstJob).outcome, 'replaced')
  assert.deepEqual(await secondJob, { outcome: 'end', result: 'new' })
  assert.equal(cancels, 1)
})

test('plain send waits and does not cancel', async () => {
  const lane = createTurnLane()
  const first = deferred()
  let cancels = 0
  const ran = []
  const firstJob = lane.submit({
    cancel: () => {
      cancels += 1
    },
    run: () => first.promise,
  })
  const secondJob = lane.submit({
    cancel: () => {
      cancels += 1
    },
    run: async () => {
      ran.push('second')
      return 'queued'
    },
  })
  first.resolve('done')
  assert.deepEqual(await firstJob, { outcome: 'end', result: 'done' })
  assert.deepEqual(await secondJob, { outcome: 'end', result: 'queued' })
  assert.equal(cancels, 0)
  assert.deepEqual(ran, ['second'])
})

test('a second send now drops the text that has not started', async () => {
  const lane = createTurnLane()
  const first = deferred()
  const ran = []
  const firstJob = lane.submit({ run: () => first.promise })
  const middle = lane.submit({
    immediate: true,
    cancel: () => first.resolve('old'),
    run: async () => {
      ran.push('middle')
      return 'middle'
    },
  })
  const last = lane.submit({
    immediate: true,
    cancel: () => {},
    run: async () => {
      ran.push('last')
      return 'last'
    },
  })
  assert.equal((await firstJob).outcome, 'replaced')
  assert.equal((await middle).outcome, 'skipped')
  assert.deepEqual(await last, { outcome: 'end', result: 'last' })
  assert.deepEqual(ran, ['last'])
})

test('plain send tells the caller it is waiting', async () => {
  const lane = createTurnLane()
  const first = deferred()
  let queued = 0
  const firstJob = lane.submit({ run: () => first.promise })
  const secondJob = lane.submit({
    onQueued: () => {
      queued += 1
    },
    run: async () => 'queued',
  })
  assert.equal(queued, 1)
  first.resolve('done')
  await firstJob
  assert.deepEqual(await secondJob, { outcome: 'end', result: 'queued' })
})

test('dropWaiting skips a message that has not started', async () => {
  const lane = createTurnLane()
  const first = deferred()
  const ran = []
  const firstJob = lane.submit({ run: () => first.promise })
  const secondJob = lane.submit({
    run: async () => {
      ran.push('second')
      return 'queued'
    },
  })
  lane.dropWaiting()
  first.resolve('done')
  assert.deepEqual(await firstJob, { outcome: 'end', result: 'done' })
  assert.equal((await secondJob).outcome, 'skipped')
  assert.deepEqual(ran, [])
})

test('send now fails when the running turn does not stop', async () => {
  const lane = createTurnLane({ interruptTimeoutMs: 20 })
  const first = deferred()
  const firstJob = lane.submit({ run: () => first.promise })
  await assert.rejects(
    lane.submit({
      immediate: true,
      cancel: () => {},
      run: async () => 'nope',
    }),
    /interrupt/,
  )
  first.resolve('done')
  assert.deepEqual(await firstJob, { outcome: 'end', result: 'done' })
})
