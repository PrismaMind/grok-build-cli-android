import assert from 'node:assert/strict'
import test from 'node:test'
import { agentWorkPending, createAgentPool } from './pool.mjs'

function fakeAgent(made, killed) {
  const agent = {
    ready: true,
    loaded: null,
    boundSession: '',
    turn: null,
    ask: false,
    permissionWait: new Map(),
    proc: {
      killed: false,
      kill() {
        this.killed = true
        killed.push(agent)
      },
    },
    setAskWriteShell(value) {
      this.ask = value === true
    },
    answerPermission(id) {
      if (!this.permissionWait.has(id)) return false
      this.permissionWait.delete(id)
      return true
    },
  }
  made.push(agent)
  return agent
}

test('two sessions get two agents and the same session keeps its agent', async () => {
  const made = []
  const pool = createAgentPool({ createAgent: () => fakeAgent(made, []) })
  const first = await pool.agentFor('session-a')
  const again = await pool.agentFor('session-a')
  const second = await pool.agentFor('session-b')
  assert.equal(first, again)
  assert.notEqual(first, second)
  assert.equal(pool.get('session-a'), first)
  assert.equal(pool.boundCount(), 2)
  assert.ok(pool.standbyAgent())
  assert.equal(made.length, 3)
})

test('a new session binds the worker that created it and leaves a fresh standby', async () => {
  const pool = createAgentPool({ createAgent: () => fakeAgent([], []) })
  const opened = await pool.bindNewSession('C:\\work', async (agent) => {
    agent.loaded = { sessionId: 'session-new', cwd: 'C:\\work' }
    return { sessionId: 'session-new' }
  })
  assert.equal(pool.get('session-new'), opened.agent)
  assert.equal(opened.agent.boundSession, 'session-new')
  assert.notEqual(pool.standbyAgent(), opened.agent)
  assert.equal(pool.standbyAgent().loaded, null)
})

test('a failed new session does not keep a second agent on that id', async () => {
  const killed = []
  const pool = createAgentPool({ createAgent: () => fakeAgent([], killed) })
  await assert.rejects(
    () => pool.bindNewSession('C:\\work', async () => {
      throw new Error('nope')
    }),
    /nope/,
  )
  assert.equal(pool.boundCount(), 0)
  assert.equal(killed.length, 1)
  assert.equal(pool.standbyAgent().proc.killed, false)
})

test('permission mode applies to the standby and to every session agent', async () => {
  const pool = createAgentPool({ createAgent: () => fakeAgent([], []) })
  pool.setAsk(true)
  const agent = await pool.agentFor('session-a')
  assert.equal(agent.ask, true)
  assert.equal(pool.standbyAgent().ask, true)
  pool.setAsk(false)
  assert.equal(agent.ask, false)
  assert.equal(pool.standbyAgent().ask, false)
})

test('a permission answer hits only the agent that holds the request', async () => {
  const pool = createAgentPool({ createAgent: () => fakeAgent([], []) })
  const first = await pool.agentFor('session-a')
  const second = await pool.agentFor('session-b')
  first.permissionWait.set(5, {})
  second.permissionWait.set(9, {})
  assert.equal(pool.answerPermission(5, 'allow-once'), true)
  assert.equal(first.permissionWait.has(5), false)
  assert.equal(second.permissionWait.has(9), true)
  assert.equal(pool.answerPermission(9, 'allow-once'), true)
  assert.equal(pool.answerPermission(1, 'allow-once'), false)
})

test('open prompt, queue, or permission keeps the session busy', () => {
  assert.equal(agentWorkPending({ turn: { sessionId: 'a' }, pending: new Map(), permissionWait: new Map() }), true)
  const pending = new Map([[1, {}]])
  assert.equal(agentWorkPending({ turn: null, pending, permissionWait: new Map() }), true)
  assert.equal(agentWorkPending({ turn: null, pending: new Map(), permissionWait: new Map([[2, {}]]) }), true)
  assert.equal(agentWorkPending({ turn: null, pending: new Map(), permissionWait: new Map() }, { waiting: 1 }), true)
  assert.equal(agentWorkPending({ turn: null, pending: new Map(), permissionWait: new Map(), planWait: new Map([[3, {}]]) }), true)
  assert.equal(agentWorkPending({ turn: null, pending: new Map(), permissionWait: new Map() }), false)
})

test('idle reap kills the oldest idle session and leaves a busy one', async () => {
  let t = 0
  const killed = []
  const pool = createAgentPool({
    createAgent: () => fakeAgent([], killed),
    now: () => t,
  })
  await pool.agentFor('session-a')
  t = 5
  await pool.agentFor('session-b')
  t = 20
  const dropped = pool.reapIdle({
    idleMs: 15,
    busy: (id) => id === 'session-b',
  })
  assert.equal(dropped, 'session-a')
  assert.equal(pool.get('session-a'), null)
  assert.ok(pool.get('session-b'))
  assert.equal(killed.length, 1)
  assert.equal(pool.reapIdle({ idleMs: 15, busy: (id) => id === 'session-b' }), null)
})

test('a leader session gets its own agent and does not take the standby', async () => {
  const made = []
  const killed = []
  const pool = createAgentPool({
    createAgent: (options = {}) => {
      const agent = fakeAgent(made, killed)
      agent.fromLeader = options.leader === true
      return agent
    },
  })
  const phone = await pool.agentFor('session-a')
  const leader = await pool.agentFor('session-b', { leader: true })
  assert.equal(phone.fromLeader, false)
  assert.equal(leader.fromLeader, true)
  assert.equal(leader.leader, true)
  assert.notEqual(phone, leader)
  assert.equal(pool.boundCount(), 2)
  assert.ok(pool.standbyAgent())
  assert.equal(made.length, 3)
})

test('an idle phone agent is replaced when the session moves to the leader', async () => {
  const killed = []
  const pool = createAgentPool({ createAgent: () => fakeAgent([], killed) })
  const phone = await pool.agentFor('session-a')
  const leader = await pool.agentFor('session-a', { leader: true })
  assert.notEqual(phone, leader)
  assert.equal(leader.leader, true)
  assert.equal(killed.length, 1)
  assert.equal(pool.get('session-a'), leader)
})

test('a busy phone agent is not replaced by a leader client', async () => {
  const pool = createAgentPool({ createAgent: () => fakeAgent([], []) })
  const phone = await pool.agentFor('session-a')
  phone.turn = {}
  await assert.rejects(() => pool.agentFor('session-a', { leader: true }))
  assert.equal(pool.get('session-a'), phone)
})

test('two claims for one new session share one agent', async () => {
  const made = []
  const pool = createAgentPool({ createAgent: () => fakeAgent(made, []) })
  const [first, second] = await Promise.all([pool.agentFor('session-a'), pool.agentFor('session-a')])
  assert.equal(first, second)
  assert.equal(pool.boundCount(), 1)
  assert.equal(made.filter((agent) => agent.boundSession === 'session-a').length, 1)
})
