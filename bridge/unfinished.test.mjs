import assert from 'node:assert/strict'
import test from 'node:test'
import {
  OTHER_WINDOW_TEXT,
  continuePrompt,
  sessionIsActive,
  turnPayload,
  unfinishedBar,
} from './unfinished.mjs'

const STAMP = '2026-10-01T12:34:40.015591200Z'
function user(text) {
  return { params: { update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text } } } }
}

function tool(id, status, command, title = 'run_terminal_command') {
  return {
    params: {
      update: {
        sessionUpdate: 'tool_call',
        toolCallId: id,
        title,
        status,
        rawInput: { command, description: title },
        _meta: { 'x.ai/tool': { name: 'run_terminal_command' } },
      },
    },
  }
}

function update(id, status) {
  return { params: { update: { sessionUpdate: 'tool_call_update', toolCallId: id, status } } }
}

function turn() {
  return { params: { update: { sessionUpdate: 'turn_completed' } } }
}

function recap() {
  return { params: { update: { sessionUpdate: 'session_recap' } } }
}

function unfinishedRows() {
  return [
    user('older task'),
    tool('call-old', 'pending', 'curl http://127.0.0.1:8787/health', 'old health'),
    user('finish measurements'),
    tool('call-run', 'in_progress', 'gradle test', 'run tests'),
  ]
}

function finishedRows() {
  return [
    user('older task'),
    tool('call-old', 'pending', 'curl http://127.0.0.1:8787/health', 'old health'),
    user('finished turn'),
    tool('call-done', 'completed', 'grok --version', 'check version'),
    update('call-done', 'completed'),
    turn(),
    recap(),
  ]
}

test('no turn_completed after the last user message shows the bar at updated_at', () => {
  const bar = unfinishedBar(unfinishedRows(), { updatedAt: STAMP })
  assert.equal(bar.show, true)
  assert.equal(bar.updatedAt, STAMP)
  assert.equal(bar.readDefault, false)
  assert.equal(bar.otherWindow, false)
  assert.equal(bar.notice, '')
  assert.match(bar.toolLines, /gradle test/)
  assert.equal(bar.toolLines.includes('curl'), false)
})

test('a pending tool still shows the bar after turn_completed', () => {
  const rows = finishedRows().concat(tool('call-left', 'pending', 'adb devices', 'check phone'))
  const bar = unfinishedBar(rows, { updatedAt: STAMP })
  assert.equal(bar.show, true)
  assert.equal(bar.readDefault, true)
  assert.match(bar.toolLines, /\[pending\] adb devices/)
})

test('an in_progress tool shows the bar', () => {
  const bar = unfinishedBar(unfinishedRows(), { updatedAt: STAMP })
  assert.equal(bar.show, true)
  assert.match(bar.toolLines, /\[in_progress\] gradle test/)
})

test('turn_completed plus session_recap and no open tool hides the bar', () => {
  const bar = unfinishedBar(finishedRows(), { updatedAt: STAMP })
  assert.equal(bar.show, false)
  assert.equal(bar.readDefault, true)
  assert.equal(bar.updatedAt, STAMP)
})

test('Read-only sends nothing and Continue uses the tool lines', () => {
  const bar = unfinishedBar(unfinishedRows(), { updatedAt: STAMP })
  assert.equal(continuePrompt({ read: true, toolLines: bar.toolLines }), null)
  const toolsOnly = continuePrompt({ read: false, toolLines: bar.toolLines })
  assert.equal(toolsOnly.length, 1)
  assert.equal(toolsOnly[0].text, bar.toolLines)
  assert.match(toolsOnly[0].text, /gradle test/)
})

test('an old compaction handoff does not hide the unfinished tools', () => {
  const rows = [
    ...unfinishedRows(),
    user('POST-COMPACTION REMINDER\nDone in this task: grok --version'),
  ]
  const bar = unfinishedBar(rows, { updatedAt: STAMP })
  assert.equal(bar.show, true)
  assert.match(bar.toolLines, /gradle test/)
})

test('an active session warns and Continue does not send', () => {
  const rows = [{ session_id: '01a034d5', pid: 1, cwd: 'C:\\work', opened_at: STAMP }]
  assert.equal(sessionIsActive(rows, '01a034d5'), true)
  assert.equal(sessionIsActive(rows, '01a0f029'), false)
  const bar = unfinishedBar(unfinishedRows(), { updatedAt: STAMP, otherWindow: true })
  assert.equal(bar.show, true)
  assert.equal(bar.otherWindow, true)
  assert.equal(bar.notice, OTHER_WINDOW_TEXT)
  assert.equal(continuePrompt({ read: false, otherWindow: true, toolLines: bar.toolLines }), null)
})

test('the bar and the continue prompt do not enable restore-code', () => {
  const bar = unfinishedBar(unfinishedRows(), { updatedAt: STAMP, otherWindow: true })
  const blocks = continuePrompt({ toolLines: bar.toolLines })
  const blob = JSON.stringify({ bar, blocks })
  assert.equal(blob.includes('--restore-code'), false)
})

test('slim turn updates keep the same bar', () => {
  const full = unfinishedBar(finishedRows(), { updatedAt: STAMP })
  const again = unfinishedBar(turnPayload(finishedRows()), { updatedAt: STAMP })
  assert.deepEqual(again, full)
})
