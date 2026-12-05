import assert from 'node:assert/strict'
import test from 'node:test'
import {
  APPROVE_TEXT,
  PLAN_HINT,
  REJECT_TEXT,
  latestPlanEntries,
  planControls,
  planEntryLine,
  isExitPlanMethod,
  planApprovalEvent,
  planApprovalResult,
  planModeView,
  planNoteText,
  planSlashSend,
  planStateLine,
} from './plan.mjs'

const FORBIDDEN = ['session/load', 'enter_plan_mode', 'exit_plan_mode']

test('a plan entry shows only the keys it has', () => {
  const full = planEntryLine({ content: 'Ship the screen', priority: 'high', status: 'pending', extra: 'no' })
  assert.match(full, /Ship the screen/)
  assert.match(full, /high/)
  assert.match(full, /pending/)
  assert.doesNotMatch(full, /extra/)
  const missing = planEntryLine({ content: 'Only text', status: 'done' })
  assert.match(missing, /Only text/)
  assert.match(missing, /done/)
  assert.doesNotMatch(missing, /priority/)
  assert.equal(planEntryLine({ priority: '' }), '')
})

test('latest plan entries keep content priority and status from the jsonl', () => {
  const lines = [
    JSON.stringify({
      params: {
        update: {
          sessionUpdate: 'plan',
          entries: [{ content: 'Old', priority: 'low', status: 'done' }],
        },
      },
    }),
    JSON.stringify({
      params: {
        update: {
          sessionUpdate: 'plan',
          entries: [
            { content: 'Ship the screen', priority: 'high', status: 'pending', pending_exit_reminder: true },
            { content: 'Later', status: 'done' },
          ],
        },
      },
    }),
  ]
  const entries = latestPlanEntries(lines)
  assert.equal(entries.length, 2)
  assert.equal(entries[0].content, 'Ship the screen')
  assert.equal(entries[0].priority, 'high')
  assert.equal(entries[0].status, 'pending')
  assert.equal(entries[0].pending_exit_reminder, undefined)
  assert.equal(planEntryLine(entries[1]), 'Later · status done')
  assert.doesNotMatch(planEntryLine(entries[1]), /priority/)
})

test('plan mode shows state and awaiting and hides the other file keys', () => {
  const view = planModeView({
    state: 'Inactive',
    awaiting_plan_approval: false,
    pending_exit_reminder: true,
    reminder_count: 4,
    was_previously_active: true,
  })
  assert.deepEqual(view, { state: 'Inactive', awaiting_plan_approval: false })
  const line = planStateLine(view)
  assert.match(line, /Inactive/)
  assert.match(line, /not awaiting approval/)
  assert.doesNotMatch(line, /pending_exit_reminder|reminder_count|was_previously_active/)
  const waiting = planStateLine(planModeView({ state: 'Active', awaiting_plan_approval: true }))
  assert.match(waiting, /Active/)
  assert.match(waiting, /awaiting approval/)
  assert.equal(planControls(view.awaiting_plan_approval), null)
})

test('approval texts are ordinary prompts and absent until approval is awaited', () => {
  const controls = planControls(true)
  assert.equal(controls.approve, APPROVE_TEXT)
  assert.equal(controls.approve, 'y')
  assert.equal(controls.reject, REJECT_TEXT)
  assert.equal(controls.reject, 'Reject plan.')
  assert.equal(planNoteText('  edit heading '), 'edit heading')
  assert.equal(planNoteText('   '), null)
  assert.equal(planNoteText(''), null)
  for (const text of [controls.approve, controls.reject, planNoteText('note')]) {
    assert.equal(FORBIDDEN.includes(text), false)
  }
  assert.equal(planControls(false), null)
  assert.equal(planControls(undefined), null)
})

test('exit_plan_mode answer is the ext result and a blank return is not an answer', () => {
  assert.equal(isExitPlanMethod('x.ai/exit_plan_mode'), true)
  assert.equal(isExitPlanMethod('_x.ai/exit_plan_mode'), true)
  assert.equal(isExitPlanMethod('session/prompt'), false)
  assert.deepEqual(planApprovalResult('approved', ''), { outcome: 'approved' })
  assert.deepEqual(planApprovalResult('abandoned', 'ignored'), { outcome: 'abandoned' })
  assert.deepEqual(planApprovalResult('cancelled', '  edit heading '), {
    outcome: 'cancelled',
    feedback: 'edit heading',
  })
  assert.equal(planApprovalResult('cancelled', '   '), null)
  assert.equal(planApprovalResult('y', ''), null)
  assert.equal(planApprovalResult('Reject plan.', ''), null)
  const event = planApprovalEvent(7, { sessionId: 'sid', planContent: '# Plan', toolCallId: 'tc' }, '')
  assert.equal(event.type, 'plan_approval')
  assert.equal(event.acpId, 7)
  assert.equal(event.sessionId, 'sid')
  assert.equal(event.planContent, '# Plan')
  assert.equal(JSON.stringify(event).includes('exit_plan_mode'), false)
  assert.equal(planApprovalEvent('', {}, 'sid'), null)
})

test('/plan in hello stays a hint', () => {
  assert.equal(PLAN_HINT.name, '/plan')
  assert.equal(PLAN_HINT.hint, 'Plan mode')
  assert.equal(planSlashSend(PLAN_HINT.name), null)
  assert.equal(planSlashSend('/rewind'), null)
  assert.equal(planSlashSend('/undo'), null)
  assert.equal(planSlashSend('/stop'), '/stop')
  console.log('assert pass /rewind and /undo do not send')
  assert.equal(FORBIDDEN.includes(PLAN_HINT.name), false)
})
