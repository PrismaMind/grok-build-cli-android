import { test } from 'node:test'
import assert from 'node:assert/strict'
import { coalesceHistory, historyWithClocks } from './history.mjs'
import {
  MISSING_USAGE,
  acceptTurn,
  classifyUsage,
  completeTurn,
  createTurnRecords,
  describeTurn,
  fillSessionUsage,
  fillTurnUsage,
  formatAcceptedAt,
  formatCost,
  pickUsage,
  renderClassified,
  sessionUsagePlan,
  turnEndPayload,
  turnUsagePlan,
  usageBody,
} from './footer.mjs'

const acceptedAt = 1_700_000_000_000

test('normal turn shows the accept time and the duration to turn_end', () => {
  const line = describeTurn({ acceptedAt, endedAt: acceptedAt + 1500, killed: false, usage: { inputTokens: 4 } })
  assert.match(line, new RegExp(formatAcceptedAt(acceptedAt).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')))
  assert.match(line, /1500 ms/)
  assert.doesNotMatch(line, /interrupted/)
  assert.match(line, /inputTokens 4/)
})

test('killed turn shows the duration to the kill and interrupted', () => {
  const line = describeTurn({ acceptedAt, endedAt: acceptedAt + 800, killed: true })
  assert.match(line, /800 ms/)
  assert.match(line, /interrupted/)
  assert.match(line, new RegExp(formatAcceptedAt(acceptedAt).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')))
  const wire = turnEndPayload({ acceptedAt }, { endedAt: acceptedAt + 800, killed: true })
  assert.equal(wire.interrupted, true)
  assert.match(wire.footer, /interrupted/)
})

test('apiDurationMs and elapsed_ms appear only when that object has them', () => {
  const withBoth = usageBody({ inputTokens: 1, apiDurationMs: 42, elapsed_ms: 90 })
  assert.match(withBoth, /apiDurationMs 42/)
  assert.match(withBoth, /elapsed_ms 90/)
  const without = usageBody({ inputTokens: 1 })
  assert.doesNotMatch(without, /apiDurationMs/)
  assert.doesNotMatch(without, /elapsed_ms/)
  const parent = describeTurn({ usage: { outputTokens: 2 }, elapsed_ms: 15 })
  assert.match(parent, /elapsed_ms 15/)
  assert.match(parent, /outputTokens 2/)
  assert.doesNotMatch(parent, /apiDurationMs/)
})

test('usage objects render only the keys they contain and the price is ticks over 1e10', () => {
  const turn = usageBody({
    turnNumber: 3,
    inputTokens: 11,
    outputTokens: 7,
    costUsdTicks: 25000000000,
    modelUsage: { ignored: true },
  })
  assert.match(turn, /turnNumber 3/)
  assert.match(turn, /inputTokens 11/)
  assert.match(turn, /outputTokens 7/)
  assert.match(turn, /cost 2\.5/)
  assert.equal(formatCost(25000000000), 'cost 2.5')
  assert.doesNotMatch(turn, /modelUsage/)
  assert.doesNotMatch(turn, /cachedReadTokens/)
  const session = usageBody({ turnCount: 2, totalTokens: 18, primaryModelId: 'grok-4' })
  assert.match(session, /turnCount 2/)
  assert.match(session, /totalTokens 18/)
  assert.match(session, /primaryModelId grok-4/)
  assert.doesNotMatch(session, /inputTokens/)
})

test('missing usage is the sentence and not a zero total', () => {
  const line = describeTurn({})
  assert.match(line, new RegExp(MISSING_USAGE))
  assert.doesNotMatch(line, /totalTokens/)
  assert.doesNotMatch(line, /cost/)
  const recorded = renderClassified(classifyUsage('No usage recorded'))
  assert.equal(recorded, MISSING_USAGE)
  assert.doesNotMatch(recorded, /0/)
})

test('Turn 999 not found is an error', () => {
  const classified = classifyUsage('Turn 999 not found')
  assert.equal(classified.kind, 'error')
  assert.match(classified.text, /Turn 999 not found/)
  const picked = pickUsage({ turns: [{ turnNumber: 1, inputTokens: 2 }] }, 999)
  assert.equal(picked.kind, 'error')
  assert.equal(picked.text, 'Turn 999 not found')
  const shown = describeTurn({ usageError: picked.text })
  assert.match(shown, /Turn 999 not found/)
})

test('grok usage plans never load a session', async () => {
  assert.equal(sessionUsagePlan({ active: true, sessionId: 'abc' }), null)
  assert.deepEqual(sessionUsagePlan({ active: false, sessionId: 'abc' }), ['usage', 'abc'])
  assert.equal(turnUsagePlan({ active: false, hasUsage: true, sessionId: 'abc', turnNumber: 3 }), null)
  assert.equal(turnUsagePlan({ active: true, hasUsage: false, sessionId: 'abc', turnNumber: 3 }), null)
  assert.equal(turnUsagePlan({ active: false, hasUsage: false, sessionId: 'abc', turnNumber: null }), null)
  assert.deepEqual(
    turnUsagePlan({ active: false, hasUsage: false, sessionId: 'abc', turnNumber: 3 }),
    ['usage', 'abc', '3'],
  )
  const calls = []
  const turn = await fillTurnUsage({
    bin: 'grok',
    active: false,
    hasUsage: false,
    sessionId: 'abc',
    turnNumber: 3,
    spawnImpl: async (bin, args) => {
      calls.push([bin, ...args])
      return JSON.stringify({ turns: [{ turnNumber: 3, outputTokens: 9, costUsdTicks: 10000000000 }] })
    },
  })
  assert.deepEqual(calls, [['grok', 'usage', 'abc', '3']])
  assert.equal(turn.kind, 'json')
  assert.match(usageBody(turn.json), /outputTokens 9/)
  assert.match(usageBody(turn.json), /cost 1/)
  const skipped = []
  const none = await fillTurnUsage({
    bin: 'grok',
    active: true,
    hasUsage: false,
    sessionId: 'abc',
    turnNumber: 3,
    spawnImpl: async () => {
      skipped.push('spawned')
      return ''
    },
  })
  assert.equal(none.kind, 'missing')
  assert.deepEqual(skipped, [])
  const session = await fillSessionUsage({
    bin: 'grok',
    active: false,
    sessionId: 'abc',
    spawnImpl: async (_bin, args) => {
      assert.deepEqual(args, ['usage', 'abc'])
      assert.ok(!args.includes('session/load'))
      assert.ok(!args.includes('--restore-code'))
      return JSON.stringify({ session: { totalTokens: 20, turnCount: 1 }, turns: [] })
    },
  })
  assert.match(renderClassified(session), /totalTokens 20/)
  assert.doesNotMatch(renderClassified(session), /turnNumber/)
})

test('history stamps turn_completed usage and a missing sentence when usage never arrived', () => {
  const items = coalesceHistory([
    { params: { update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'A' } } } },
    {
      params: {
        update: {
          sessionUpdate: 'turn_completed',
          elapsed_ms: 33,
          usage: { inputTokens: 5, costUsdTicks: 25000000000, apiDurationMs: 12 },
        },
      },
    },
    { params: { update: { sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'next' } } } },
    { params: { update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: 'B' } } } },
  ])
  const first = items.find((it) => it.kind === 'assistant' && it.text === 'A')
  const second = items.find((it) => it.kind === 'assistant' && it.text === 'B')
  assert.match(first.footer, /inputTokens 5/)
  assert.match(first.footer, /cost 2\.5/)
  assert.match(first.footer, /apiDurationMs 12/)
  assert.match(first.footer, /elapsed_ms 33/)
  assert.equal(second.footer, MISSING_USAGE)
})

function line(sessionUpdate, extra = {}) {
  return { params: { update: { sessionUpdate, ...extra } } }
}
function userLine(text) {
  return line('user_message_chunk', { content: { type: 'text', text } })
}
function assistantLine(text) {
  return line('agent_message_chunk', { content: { type: 'text', text } })
}
function doneLine(usage) {
  const update = { sessionUpdate: 'turn_completed' }
  if (usage) update.usage = usage
  return { params: { update } }
}
function priorItems(lines) {
  return coalesceHistory(lines, { pin: false })
}
function clockOf(ms) {
  return formatAcceptedAt(ms).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
}

test('history clocks bind to the turn index captured at accept', async () => {
  const rows = [
    {
      name: 'two turns without turnNumber',
      async run() {
        const records = createTurnRecords()
        const lines = []
        const secondAt = acceptedAt + 5000
        acceptTurn(records, 's1', priorItems(lines), acceptedAt)
        records.noteTurnUsage('s1', { sessionUpdate: 'turn_completed', usage: { inputTokens: 1 } })
        await completeTurn(records, {
          sessionId: 's1', killed: false, endedAt: acceptedAt + 1000, active: false, bin: 'grok',
          spawnImpl: async () => { throw new Error('should not spawn') },
        })
        lines.push(userLine('q1'), assistantLine('A'), doneLine({ inputTokens: 1 }))
        acceptTurn(records, 's1', priorItems(lines), secondAt)
        records.noteTurnUsage('s1', { sessionUpdate: 'turn_completed', usage: { outputTokens: 4 } })
        await completeTurn(records, {
          sessionId: 's1', killed: false, endedAt: secondAt + 1200, active: false, bin: 'grok',
          spawnImpl: async () => { throw new Error('should not spawn') },
        })
        lines.push(userLine('q2'), assistantLine('B'), doneLine({ outputTokens: 4 }))
        const items = historyWithClocks(lines, records.historyClocks('s1'), { maxItems: 50 })
        const first = items.find((it) => it.text === 'A')
        const second = items.find((it) => it.text === 'B')
        assert.match(first.footer, new RegExp(clockOf(acceptedAt)))
        assert.match(first.footer, /1000 ms/)
        assert.match(first.footer, /inputTokens 1/)
        assert.doesNotMatch(first.footer, /1200 ms/)
        assert.doesNotMatch(first.footer, /outputTokens 4/)
        assert.match(second.footer, new RegExp(clockOf(secondAt)))
        assert.match(second.footer, /1200 ms/)
        assert.match(second.footer, /outputTokens 4/)
        assert.doesNotMatch(second.footer, /1000 ms/)
        assert.doesNotMatch(second.footer, /inputTokens 1/)
      },
    },
    {
      name: 'filled usage then a later turn that already has usage',
      async run() {
        const records = createTurnRecords()
        const lines = []
        acceptTurn(records, 's1', priorItems(lines), acceptedAt)
        records.noteTurnUsage('s1', { sessionUpdate: 'turn_completed', turnNumber: 3 })
        const wire = await completeTurn(records, {
          sessionId: 's1', killed: false, endedAt: acceptedAt + 800, active: false, bin: 'grok',
          spawnImpl: async (_bin, args) => {
            assert.deepEqual(args, ['usage', 's1', '3'])
            assert.ok(!args.includes('session/load'))
            assert.ok(!args.includes('--restore-code'))
            return JSON.stringify({ turns: [{ turnNumber: 3, inputTokens: 9, costUsdTicks: 10000000000 }] })
          },
        })
        assert.match(wire.footer, /inputTokens 9/)
        assert.match(wire.footer, /cost 1\b/)
        lines.push(
          userLine('q1'), assistantLine('A'), doneLine(),
          userLine('q2'), assistantLine('B'), doneLine({ outputTokens: 2 }),
        )
        const items = historyWithClocks(lines, records.historyClocks('s1'), { maxItems: 50 })
        const first = items.find((it) => it.text === 'A')
        const second = items.find((it) => it.text === 'B')
        assert.match(first.footer, /inputTokens 9/)
        assert.match(first.footer, /cost 1\b/)
        assert.match(first.footer, /800 ms/)
        assert.doesNotMatch(first.footer, /no usage recorded/)
        assert.match(second.footer, /outputTokens 2/)
        assert.doesNotMatch(second.footer, /inputTokens 9/)
      },
    },
    {
      name: 'older missing footer does not take the later fill',
      async run() {
        const records = createTurnRecords()
        const lines = [userLine('oldq'), assistantLine('OLD'), doneLine()]
        acceptTurn(records, 's1', priorItems(lines), acceptedAt)
        records.noteTurnUsage('s1', { sessionUpdate: 'turn_completed', turnNumber: 3 })
        await completeTurn(records, {
          sessionId: 's1', killed: false, endedAt: acceptedAt + 800, active: false, bin: 'grok',
          spawnImpl: async () => JSON.stringify({
            turns: [{ turnNumber: 3, inputTokens: 9, costUsdTicks: 10000000000 }],
          }),
        })
        lines.push(userLine('q'), assistantLine('A'), doneLine())
        const clocks = records.historyClocks('s1')
        assert.equal(clocks[0].turnIndex, 1)
        const items = historyWithClocks(lines, clocks, { maxItems: 50 })
        const older = items.find((it) => it.text === 'OLD')
        const filled = items.find((it) => it.text === 'A')
        assert.equal(older.footer, MISSING_USAGE)
        assert.doesNotMatch(older.footer, /inputTokens 9/)
        assert.doesNotMatch(older.footer, /cost 1/)
        assert.match(filled.footer, /inputTokens 9/)
        assert.match(filled.footer, /cost 1\b/)
        assert.match(filled.footer, /800 ms/)
        assert.doesNotMatch(filled.footer, /no usage recorded/)
      },
    },
  ]
  for (const row of rows) await row.run()
})

test('completeTurn keeps the accept clock through a kill and does not spawn when usage arrived', async () => {
  const records = createTurnRecords()
  records.beginTurn('s1', acceptedAt)
  records.noteTurnUsage('s1', {
    sessionUpdate: 'turn_completed',
    turnNumber: 4,
    elapsed_ms: 20,
    usage: { turnNumber: 4, inputTokens: 6 },
  })
  let spawned = false
  const wire = await completeTurn(records, {
    sessionId: 's1',
    killed: true,
    endedAt: acceptedAt + 400,
    active: false,
    bin: 'grok',
    spawnImpl: async () => {
      spawned = true
      return ''
    },
  })
  assert.equal(spawned, false)
  assert.equal(wire.interrupted, true)
  assert.equal(wire.acceptedAt, acceptedAt)
  assert.equal(wire.elapsed_ms, 20)
  assert.equal(wire.usage.inputTokens, 6)
  assert.match(wire.footer, /400 ms/)
  assert.match(wire.footer, /interrupted/)
  assert.equal(wire.apiDurationMs, undefined)
})
