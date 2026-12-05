import assert from 'node:assert/strict'
import test from 'node:test'
import { createHostFrameHandler, socketOpenMessages } from './host-snapshot.mjs'

test('the server host handler replays a permission card with its options', async () => {
  const params = {
    sessionId: 'live',
    toolCall: { title: 'Delete file' },
    options: [{ optionId: 'allow-once', name: 'Allow once' }],
  }
  const agent = {
    permissionWait: new Map([[9, params]]),
    planWait: new Map(),
  }
  const pool = {
    ask: () => true,
    boundEntries: () => [['live', agent]],
    busyCount: () => 1,
    readyAgent: () => ({ capabilities: { modelState: { availableModels: [{ id: 'grok' }] } } }),
    pendingPlanApprovals: () => [{ type: 'plan_approval', acpId: 4, sessionId: 'live', planContent: 'ship' }],
  }
  const lanes = { snapshot: () => ({ items: [{ id: 'q', text: 'later' }] }) }
  const handler = createHostFrameHandler({
    pool,
    lanes,
    sessionBusy: () => true,
    desktopWindow: async () => ({ otherWindow: false }),
    handleWs: async () => {},
  })
  let sent = null
  await handler({ id: 1, op: 'status' }, (frame) => { sent = frame })
  const card = sent.result.permissionPending[0]
  assert.equal(card.type, 'permission')
  assert.equal(card.acpId, 9)
  assert.equal(card.title, 'Delete file')
  assert.ok(card.options.some((option) => option.optionId === 'allow-once'))
  const replay = socketOpenMessages(sent.result)
  assert.ok(replay.some((message) => message.type === 'plan_approval'))
  const permission = replay.find((message) => message.type === 'permission')
  assert.ok(permission.options.length > 0)
  assert.equal(sent.result.modelState.availableModels[0].id, 'grok')
  console.log('assert pass socket open replays the permission card')
})
