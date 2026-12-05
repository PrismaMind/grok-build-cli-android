import assert from 'node:assert/strict'
import test from 'node:test'
import { desktopWindowFlags, promptDrive, sessionIsResident } from './leader.mjs'

const LIST = {
  sessions: [
    { sessionId: 'desk', resident: true },
    { sessionId: 'embedded', resident: false },
  ],
}

test('resident is only the leader-held session', () => {
  assert.equal(sessionIsResident(LIST, 'desk'), true)
  assert.equal(sessionIsResident(LIST, 'embedded'), false)
  assert.equal(sessionIsResident(LIST, 'missing'), false)
  assert.equal(sessionIsResident({}, 'desk'), false)
  assert.equal(sessionIsResident({ result: LIST }, 'desk'), true)
  assert.equal(sessionIsResident({ result: LIST }, 'embedded'), false)
})

test('an embedded desktop window still blocks and a leader window is shared', () => {
  assert.deepEqual(desktopWindowFlags(false, false), { otherWindow: false, leaderShared: false })
  assert.deepEqual(desktopWindowFlags(true, false), { otherWindow: true, leaderShared: false })
  assert.deepEqual(desktopWindowFlags(true, true), { otherWindow: false, leaderShared: true })
})

test('prompt drive keeps a leader client and refuses an embedded window', () => {
  assert.equal(promptDrive({}), 'phone')
  assert.equal(promptDrive({ active: true, resident: false }), 'refuse')
  assert.equal(promptDrive({ active: true, resident: true }), 'leader')
  assert.equal(promptDrive({ active: false, leaderBound: true }), 'leader')
})
