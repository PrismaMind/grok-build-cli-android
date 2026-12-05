import { test } from 'node:test'
import assert from 'node:assert/strict'
import { coalesceHistory, pinLastAssistant } from './history.mjs'

test('coalesce user and assistant chunks', () => {
  const items = coalesceHistory([
    JSON.stringify({
      params: { update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'Hel' } } },
    }),
    JSON.stringify({
      params: { update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'lo' } } },
    }),
    JSON.stringify({
      params: { update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'Hi' } } },
    }),
  ])
  assert.equal(items.length, 2)
  assert.equal(items[0].kind, 'user')
  assert.equal(items[0].text, 'Hello')
  assert.equal(items[1].kind, 'assistant')
  assert.equal(items[1].text, 'Hi')
})

test('plan updates stay out of the chat list', () => {
  const items = coalesceHistory([
    { params: { update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'done' } } } },
    {
      params: {
        update: {
          sessionUpdate: 'plan',
          entries: [{ content: 'Ship the screen', status: 'pending' }],
        },
      },
    },
    {
      params: {
        update: {
          sessionUpdate: 'plan',
          entries: [{ content: 'Ship the screen', status: 'done' }],
        },
      },
    },
  ])
  assert.equal(items.map((item) => item.kind).join(','), 'assistant')
  assert.equal(items.some((item) => item.kind === 'plan'), false)
})

test('thoughts stay in history', () => {
  const items = coalesceHistory([
    { params: { update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'Q' } } } },
    { params: { update: { sessionUpdate: 'agent_thought_chunk', content: { type: 'text', text: 'hmm' } } } },
    { params: { update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'A' } } } },
  ])
  assert.equal(items.map((i) => i.kind).join(','), 'user,thought,assistant')
  assert.equal(items[1].text, 'hmm')
})

test('unfinished tool stays pending', () => {
  const items = coalesceHistory([
    {
      params: {
        update: {
          sessionUpdate: 'tool_call',
          toolCallId: '1',
          title: 'run_terminal_command',
          rawInput: { command: 'cp apk /tmp/out/' },
        },
      },
    },
  ])
  assert.equal(items.length, 1)
  assert.equal(items[0].kind, 'tool')
  assert.equal(items[0].status, 'pending')
  assert.match(items[0].title, /run_terminal_command|terminal/i)
})

test('pin last assistant after many tools', () => {
  const items = [{ kind: 'assistant', text: 'done' }]
  for (let i = 0; i < 30; i++) items.push({ kind: 'tool', toolCallId: String(i), title: 't', status: 'completed' })
  const pinned = pinLastAssistant(items, 10)
  assert.equal(pinned[pinned.length - 1].kind, 'assistant')
  assert.equal(pinned[pinned.length - 1].text, 'done')
})

test('pin keeps the last user question in a long window', () => {
  const items = [{ kind: 'user', text: 'task' }, { kind: 'assistant', text: 'done' }]
  for (let i = 0; i < 30; i++) items.push({ kind: 'tool', toolCallId: String(i), title: 't', status: 'completed' })
  const pinned = pinLastAssistant(items, 10)
  assert.equal(pinned[0].kind, 'user')
  assert.equal(pinned[0].text, 'task')
  assert.equal(pinned[pinned.length - 1].kind, 'assistant')
  assert.equal(pinned.length, 10)
})

test('pin keeps the user who opened the turn the window cuts', () => {
  const items = [{ kind: 'user', text: 'first' }]
  for (let i = 0; i < 30; i++) items.push({ kind: 'tool', toolCallId: `a${i}`, title: 't', status: 'completed' })
  items.push({ kind: 'user', text: 'second' })
  for (let i = 0; i < 8; i++) items.push({ kind: 'tool', toolCallId: `b${i}`, title: 't', status: 'completed' })
  const pinned = pinLastAssistant(items, 12)
  assert.equal(pinned[0].text, 'first')
  assert.equal(pinned.some((it) => it.text === 'second'), true)
  assert.equal(pinned.length, 12)
})

test('auto-compact becomes visible notices', () => {
  const items = coalesceHistory([
    {
      params: {
        update: { sessionUpdate: 'auto_compact_started', percentage: 81, tokens_used: 206228 },
      },
    },
    {
      params: {
        update: {
          sessionUpdate: 'auto_compact_completed',
          tokens_before: 206228,
          tokens_after: 41139,
        },
      },
    },
  ])
  assert.deepEqual(
    items.map((item) => item.text),
    ['Compacting context (81%)', 'Context compacted (206k → 41k)'],
  )
})

test('a bubble keeps the time of its first chunk', () => {
  const first = 1789057304206
  const items = coalesceHistory([
    {
      timestamp: 1789057304,
      params: {
        _meta: { agentTimestampMs: first },
        update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'Hel' } },
      },
    },
    {
      timestamp: 1789057309,
      params: {
        _meta: { agentTimestampMs: 1789057309999 },
        update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'lo' } },
      },
    },
    {
      timestamp: 1789057311,
      params: {
        update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'A' } },
      },
    },
  ])
  assert.equal(items[0].text, 'Hello')
  assert.equal(items[0].at, new Date(first).toISOString())
  assert.equal(items[1].at, new Date(1789057311 * 1000).toISOString())
})

test('tool call updates merge', () => {
  const items = coalesceHistory([
    {
      params: {
        update: { sessionUpdate: 'tool_call', toolCallId: '1', title: 'read_file', rawInput: { path: 'a.ts' } },
      },
    },
    {
      params: {
        update: {
          sessionUpdate: 'tool_call_update',
          toolCallId: '1',
          status: 'completed',
          content: [{ content: { type: 'text', text: 'ok' } }],
        },
      },
    },
  ])
  assert.equal(items.length, 1)
  assert.equal(items[0].status, 'completed')
  assert.equal(items[0].output, 'ok')
})
