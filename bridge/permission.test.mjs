import assert from 'node:assert/strict'
import test from 'node:test'
import {
  AGENT_ARGS,
  LEADER_AGENT_ARGS,
  ASK_SWITCH_LABEL,
  ASK_WRITE_SHELL_DEFAULT,
  allowOptionId,
  optionDeniesDeletion,
  permissionAcpResult,
  permissionChoice,
  permissionChoiceMessage,
  permissionDecision,
  permissionReply,
} from './permission.mjs'

const MIXED = {
  options: [
    { optionId: 'reject-once', name: 'Reject once' },
    { optionId: 'allow-once', name: 'Allow once', kind: 'allow_once' },
    { optionId: 'allow-always', name: 'Allow always' },
  ],
}

const DELETION = {
  toolCall: { title: 'Delete notes/old.md', kind: 'delete' },
  options: [
    { optionId: 'allow-once', name: 'Allow once' },
    { optionId: 'reject-once', name: 'Reject once' },
  ],
}

test('switch off allows the first allow option and shows no card', () => {
  assert.equal(ASK_WRITE_SHELL_DEFAULT, false)
  assert.equal(ASK_SWITCH_LABEL, 'Ask before write & shell')
  assert.deepEqual(AGENT_ARGS, ['agent', '--always-approve', '--no-leader', 'stdio'])
  assert.deepEqual(LEADER_AGENT_ARGS, ['agent', '--always-approve', '--leader', 'stdio'])
  const decision = permissionDecision(ASK_WRITE_SHELL_DEFAULT, MIXED)
  assert.equal(decision.card, null)
  assert.equal(decision.outcome.optionId, 'allow-once')
  assert.equal(allowOptionId(MIXED.options), 'allow-once')
  assert.equal(permissionDecision(false, { options: [] }).outcome.optionId, 'allow-once')
  assert.equal(permissionDecision(false, {}).card, null)
})

test('switch on returns the request options and not the auto allow', () => {
  const off = permissionDecision(false, MIXED)
  const on = permissionDecision(true, MIXED)
  assert.equal(on.outcome, null)
  assert.deepEqual(on.card.map((option) => option.optionId), ['reject-once', 'allow-once', 'allow-always'])
  assert.notDeepEqual(on, off)
  assert.notEqual(JSON.stringify(on.card), off.outcome.optionId)
})

test('a deletion card can deny the deletion and the choice is that option id', () => {
  const on = permissionDecision(true, DELETION)
  const denial = on.card.find(optionDeniesDeletion)
  assert.ok(denial)
  assert.equal(denial.optionId, 'reject-once')
  const choice = permissionChoice(denial.optionId)
  assert.equal(choice.optionId, denial.optionId)
  assert.equal(choice.outcome, 'selected')
  const added = permissionDecision(true, {
    toolCall: { title: 'rm -rf build' },
    options: [{ optionId: 'allow-once', name: 'Allow once' }],
  })
  const extra = added.card.find(optionDeniesDeletion)
  assert.equal(extra.optionId, 'reject-once')
  assert.match(extra.name, /Deny deletion/)
  const message = permissionChoiceMessage(7, extra.optionId)
  assert.equal(message.type, 'permission_choice')
  assert.equal(message.optionId, 'reject-once')
  const sent = [offId(MIXED), denial.optionId, extra.optionId, message.type, message.optionId]
  for (const value of sent) assert.notEqual(value, 'session/load')
  assert.equal(permissionChoice('session/load'), null)
  assert.equal(permissionChoiceMessage(7, 'session/load'), null)
})

test('the ACP result nests outcome and an empty card does not wait', () => {
  const off = permissionReply(false, MIXED)
  const nested = { outcome: { outcome: 'selected', optionId: 'allow-once' } }
  const flat = { outcome: 'selected', optionId: 'allow-once' }
  assert.equal(off.wait, false)
  assert.equal(off.card, null)
  assert.deepEqual(off.result, nested)
  assert.notDeepEqual(off.result, flat)
  assert.equal(off.result.outcome.outcome, 'selected')
  assert.notEqual(off.result.outcome, 'selected')
  const picked = permissionAcpResult('reject-once')
  assert.deepEqual(picked, { outcome: { outcome: 'selected', optionId: 'reject-once' } })
  assert.notDeepEqual(picked, { outcome: 'selected', optionId: 'reject-once' })
  assert.equal(permissionAcpResult('session/load'), null)
  const emptyOn = permissionReply(true, { options: [] })
  assert.equal(emptyOn.wait, false)
  assert.equal(emptyOn.card, null)
  assert.deepEqual(emptyOn.result, nested)
  const emptyDelete = permissionReply(true, { toolCall: { title: 'Delete notes/old.md' }, options: [] })
  assert.equal(emptyDelete.wait, true)
  assert.equal(emptyDelete.result, null)
  assert.equal(emptyDelete.card.find(optionDeniesDeletion).optionId, 'reject-once')
  const flushed = permissionReply(false, DELETION)
  assert.deepEqual(flushed.result, nested)
  assert.notDeepEqual(flushed.result, flat)
})

function offId(request) {
  return permissionDecision(false, request).outcome.optionId
}
