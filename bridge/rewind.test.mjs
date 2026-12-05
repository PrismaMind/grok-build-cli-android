import assert from 'node:assert/strict'
import test from 'node:test'
import { rewindCall, rewindGesture, rewindIsPrompt, REWIND_FILES_STAY } from './rewind.mjs'

test('a -32601 answer hides the rewind gesture and any other answer shows it', () => {
  const hidden = rewindGesture({ code: -32601 })
  assert.equal(hidden.show, false)
  assert.equal(hidden.label, '')
  assert.equal(hidden.dialog, '')
  const beforeAnyAnswer = rewindGesture(null)
  assert.equal(beforeAnyAnswer.show, true)
  assert.equal(beforeAnyAnswer.label, 'Rewind conversation here')
  assert.equal(beforeAnyAnswer.dialog, REWIND_FILES_STAY)
  assert.match(beforeAnyAnswer.dialog, /files on disk will remain unchanged/i)
  const other = rewindGesture({ code: -32602 })
  assert.equal(other.show, true)
  assert.equal(other.label, 'Rewind conversation here')
  assert.equal(other.dialog, REWIND_FILES_STAY)
  console.log('assert pass -32601 hides Rewind conversation here')
  console.log('assert pass no answer shows Rewind conversation here')
  console.log('assert pass dialog files on disk will remain unchanged')
})

test('a rewind call stays in the rewind family and is not a prompt', () => {
  const call = rewindCall({ sessionId: 'sess-1' })
  assert.equal(call.method.startsWith('rewind/'), true)
  assert.equal(call.params.sessionId, 'sess-1')
  assert.deepEqual(Object.keys(call.params), ['sessionId'])
  assert.equal(rewindIsPrompt(call), false)
  const blob = JSON.stringify(call)
  assert.equal(call.method.includes('/rewind'), false)
  assert.equal(call.method.includes('/undo'), false)
  assert.equal(call.method.includes('prompt'), false)
  assert.equal(blob.includes('/rewind'), false)
  assert.equal(blob.includes('/undo'), false)
  assert.equal(blob.includes('--restore-code'), false)
  console.log('assert pass rewind method is not a prompt')
})
