import assert from 'node:assert/strict'
import test from 'node:test'
import { forkCall, forkIsPrompt, forkMenu } from './fork.mjs'

test('a -32601 answer hides Fork and any other answer shows it', () => {
  const hidden = forkMenu({ code: -32601 })
  assert.equal(hidden.show, false)
  assert.equal(hidden.label, '')
  assert.deepEqual(hidden.choices, [])
  const shown = forkMenu({ ok: true })
  assert.equal(shown.show, true)
  assert.equal(shown.label, 'Fork')
  assert.equal(shown.choices.length, 2)
  assert.equal(shown.choices[0].id, 'same-tree')
  assert.equal(shown.choices[1].id, 'worktree')
  assert.equal(shown.choices[0].label, 'Same tree')
  assert.equal(shown.choices[1].label, 'Worktree')
  const beforeAnyAnswer = forkMenu(null)
  assert.equal(beforeAnyAnswer.show, true)
  assert.equal(beforeAnyAnswer.label, 'Fork')
  console.log('assert pass -32601 hides Fork')
  console.log('assert pass Fork same tree first worktree second')
})

test('a fork choice is x.ai/session/fork and not a prompt', () => {
  for (const choice of ['same-tree', 'worktree']) {
    const call = forkCall({ sessionId: 'sess-1', choice })
    assert.equal(call.method, 'x.ai/session/fork')
    assert.equal(call.params.sessionId, 'sess-1')
    assert.equal(forkIsPrompt(call), false)
    const params = JSON.stringify(call.params)
    assert.equal(params.includes('/fork'), false)
    assert.equal(String(call.choice).includes('/fork'), false)
    assert.equal(call.method.includes('prompt'), false)
    assert.equal(params.includes('session/prompt'), false)
  }
  console.log('assert pass x.ai/session/fork is not a prompt')
})
