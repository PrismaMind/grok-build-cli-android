import { test } from 'node:test'
import assert from 'node:assert/strict'
import { sessionUpdateParams } from './session-update.mjs'

test('forwards grok auto-compact notifications', () => {
  const params = sessionUpdateParams({
    method: '_x.ai/session/update',
    params: {
      sessionId: 's1',
      update: { sessionUpdate: 'auto_compact_started', percentage: 81 },
    },
  })
  assert.equal(params.update.sessionUpdate, 'auto_compact_started')
  assert.equal(params.sessionId, 's1')
})

test('plain session/update still passes through', () => {
  const params = sessionUpdateParams({
    method: 'session/update',
    params: { sessionId: 's1', update: { sessionUpdate: 'agent_message_chunk' } },
  })
  assert.equal(params.update.sessionUpdate, 'agent_message_chunk')
})

test('unknown methods are not session updates', () => {
  assert.equal(sessionUpdateParams({ method: 'session/request_permission', params: {} }), null)
})
