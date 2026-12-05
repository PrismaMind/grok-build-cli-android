import assert from 'node:assert/strict'
import test from 'node:test'
import { classifySend, createWaitQueue } from './queue.mjs'

test('two ordinary sends keep both texts in order', () => {
  const queue = createWaitQueue()
  const first = classifySend({ busy: true, immediate: false, text: 'first' })
  const second = classifySend({ busy: true, immediate: false, text: 'second' })
  assert.equal(first.cancel, false)
  assert.equal(first.store, true)
  assert.equal(second.cancel, false)
  assert.equal(second.store, true)
  assert.ok(queue.append(first.text))
  assert.ok(queue.append(second.text))
  assert.deepEqual(queue.list().map((item) => item.text), ['first', 'second'])
})

test('editing a waiting text changes the text that will run', () => {
  const queue = createWaitQueue()
  queue.append('first')
  queue.append('second')
  const id = queue.list()[0].id
  const edited = queue.edit(id, 'first edited')
  assert.equal(edited[0].text, 'first edited')
  const next = queue.shift()
  assert.equal(next.text, 'first edited')
  assert.deepEqual(next.blocks, [{ type: 'text', text: 'first edited' }])
  assert.equal(queue.shift().text, 'second')
})

test('discarding one waiting text does not send it and keeps the other', () => {
  const queue = createWaitQueue()
  queue.append('keep')
  queue.append('discard')
  const id = queue.list()[1].id
  const left = queue.discard(id)
  assert.deepEqual(left.map((item) => item.text), ['keep'])
  const ran = []
  let item = queue.shift()
  while (item) {
    ran.push(item.text)
    item = queue.shift()
  }
  assert.deepEqual(ran, ['keep'])
})

test('taking one waiting text removes only that text', () => {
  const queue = createWaitQueue()
  queue.append('keep')
  queue.append('now', { blocks: [{ type: 'text', text: 'now' }] })
  const id = queue.list()[1].id
  const taken = queue.take(id)
  assert.equal(taken.text, 'now')
  assert.deepEqual(taken.blocks, [{ type: 'text', text: 'now' }])
  assert.deepEqual(queue.list().map((item) => item.text), ['keep'])
  assert.equal(queue.take(id), null)
})

test('send now is not stored and an ordinary send does not cancel', () => {
  const queue = createWaitQueue()
  queue.append('waiting')
  const before = queue.list()
  const now = classifySend({ busy: true, immediate: true, text: 'now' })
  assert.equal(now.store, false)
  assert.equal(now.cancel, true)
  assert.equal(now.text, 'now')
  assert.deepEqual(queue.list(), before)
  const plain = classifySend({ busy: true, immediate: false, text: 'more' })
  assert.equal(plain.cancel, false)
  assert.equal(plain.store, true)
  assert.equal(classifySend({ busy: false, immediate: false, text: 'idle' }).store, false)
  assert.equal(queue.edit('missing', 'x'), null)
  assert.equal(queue.edit(before[0].id, '   '), null)
  assert.deepEqual(queue.list(), before)
})
