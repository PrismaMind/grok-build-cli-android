import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { compareSessionRows, deleteSession, lastActionStamp, listSessions, renameSession, rowGesture } from './sessions.mjs'

const TITLE = 'TITLE_generated_alpha'
const SESSION_SUMMARY = 'SUMMARY_session_beta'
const LAST_TURN = 'TURN_LINE_ultra_gamma'
const LAST_RECAP = 'RECAP_long_delta'
const UPDATED_AT = '2026-10-01T20:05:39.141603900Z'
const SESSION_ID = '01sprint8-0000-4000-8000-000000000001'

test('list shows last_turn_summary, rename is manual, delete waits for confirmation, swipe removes nothing', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-session-row-'))
  const cwd = path.join(root, 'project')
  const dir = path.join(root, encodeURIComponent(cwd), SESSION_ID)
  const summaryPath = path.join(dir, 'summary.json')
  try {
    fs.mkdirSync(dir, { recursive: true })
    const fixture = {
      info: { id: SESSION_ID, cwd },
      generated_title: TITLE,
      session_summary: SESSION_SUMMARY,
      last_turn_summary: LAST_TURN,
      last_recap: LAST_RECAP,
      updated_at: UPDATED_AT,
      title_is_manual: false,
      num_chat_messages: 3,
    }
    fs.writeFileSync(summaryPath, `${JSON.stringify(fixture)}\n`)

    const listed = await listSessions({ sessionsRoot: root })
    assert.equal(listed.length, 1)
    const row = listed[0]
    assert.equal(row.id, SESSION_ID)
    assert.equal(row.title, TITLE)
    assert.equal(row.updatedAt, UPDATED_AT)
    assert.equal(row.createdAt, '')
    assert.equal(row.lastActionAt, UPDATED_AT)
    assert.equal(row.working, false)
    assert.equal(row.active, false)
    assert.equal(row.shortLine, LAST_TURN)
    assert.equal(row.lastTurnSummary, LAST_TURN)
    assert.notEqual(row.shortLine, SESSION_SUMMARY)
    assert.notEqual(row.shortLine, LAST_RECAP)
    assert.notEqual(row.lastTurnSummary, row.summary)
    assert.equal(row.titleIsManual, false)

    const renamedTitle = 'Renamed by phone'
    const renamed = await renameSession({ sessionsRoot: root, sessionId: SESSION_ID, title: renamedTitle })
    assert.equal(renamed.ok, true)
    assert.equal(renamed.titleIsManual, true)
    const afterRename = await listSessions({ sessionsRoot: root })
    assert.equal(afterRename.length, 1)
    assert.equal(afterRename[0].title, renamedTitle)
    assert.equal(afterRename[0].titleIsManual, true)
    assert.equal(afterRename[0].shortLine, LAST_TURN)
    const stored = JSON.parse(fs.readFileSync(summaryPath, 'utf8'))
    assert.equal(stored.generated_title, renamedTitle)
    assert.equal(stored.title_is_manual, true)
    assert.equal(stored.session_summary, SESSION_SUMMARY)
    assert.equal(stored.last_turn_summary, LAST_TURN)
    assert.equal(stored.last_recap, LAST_RECAP)

    const swipe = rowGesture('swipe')
    assert.equal(swipe.remove, false)
    assert.equal(swipe.open, false)
    if (swipe.remove) {
      await deleteSession({ sessionsRoot: root, sessionId: SESSION_ID, confirm: true })
    }
    assert.equal(fs.existsSync(summaryPath), true)
    const afterSwipe = await listSessions({ sessionsRoot: root })
    assert.equal(afterSwipe.some((item) => item.id === SESSION_ID), true)

    const longPress = rowGesture('longPress')
    assert.equal(longPress.open, false)
    assert.equal(longPress.rename, true)
    assert.equal(longPress.remove, false)
    const tap = rowGesture('tap')
    assert.equal(tap.open, true)
    assert.equal(tap.rename, false)

    const held = await deleteSession({ sessionsRoot: root, sessionId: SESSION_ID, confirm: false })
    assert.equal(held.removed, false)
    assert.equal(fs.existsSync(summaryPath), true)
    const stillListed = await listSessions({ sessionsRoot: root })
    assert.equal(stillListed.some((item) => item.id === SESSION_ID), true)

    const removed = await deleteSession({ sessionsRoot: root, sessionId: SESSION_ID, confirm: true })
    assert.equal(removed.removed, true)
    const afterDelete = await listSessions({ sessionsRoot: root })
    assert.equal(afterDelete.some((item) => item.id === SESSION_ID), false)
    assert.equal(fs.existsSync(summaryPath), false)
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})

test('last action is the later journal time and working follows the phone turn', async () => {
  const created = '2026-10-01T18:00:00.000Z'
  const updated = '2026-10-01T20:05:39.141Z'
  const journal = new Date('2026-10-02T01:00:00.000Z')
  assert.equal(lastActionStamp({ updatedAt: updated, lastActiveAt: updated, journalAt: journal.toISOString() }), journal.toISOString())
  assert.equal(lastActionStamp({ updatedAt: '', lastActiveAt: '', journalAt: '' }), '')
  assert.equal(lastActionStamp({ updatedAt: updated, journalAt: created }), created)
  assert.equal(
    lastActionStamp({
      updatedAt: '2026-11-07T14:21:43.068Z',
      lastActiveAt: '2026-11-03T16:21:20.521Z',
      journalAt: '2026-11-03T10:38:46.800Z',
    }),
    '2026-11-03T16:21:20.521Z',
  )
  assert.equal(lastActionStamp({ updatedAt: updated, lastActiveAt: '', journalAt: '' }), updated)

  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-session-action-'))
  const cwd = path.join(root, 'project')
  const dir = path.join(root, encodeURIComponent(cwd), SESSION_ID)
  try {
    fs.mkdirSync(dir, { recursive: true })
    fs.writeFileSync(path.join(dir, 'summary.json'), `${JSON.stringify({
      info: { id: SESSION_ID, cwd },
      generated_title: TITLE,
      created_at: created,
      updated_at: updated,
      last_active_at: updated,
      last_turn_summary: LAST_TURN,
    })}\n`)
    const journalPath = path.join(dir, 'updates.jsonl')
    fs.writeFileSync(journalPath, '{}\n')
    fs.utimesSync(journalPath, journal, journal)
    const journalAt = fs.statSync(journalPath).mtime.toISOString()
    const listed = await listSessions({
      sessionsRoot: root,
      isWorking: (id) => id === SESSION_ID,
    })
    assert.equal(listed.length, 1)
    assert.equal(listed[0].createdAt, created)
    assert.equal(listed[0].updatedAt, updated)
    assert.equal(listed[0].lastActionAt, journalAt)
    assert.ok(Date.parse(listed[0].lastActionAt) > Date.parse(updated))
    assert.equal(listed[0].working, true)
    assert.equal(listed[0].active, false)
    assert.equal(listed[0].shortLine, LAST_TURN)
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})

test('a git refresh of updated_at does not lift an old session', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-session-git-'))
  const cwd = path.join(root, 'project')
  function writeRow(id, updatedAt, lastActiveAt) {
    const dir = path.join(root, encodeURIComponent(cwd), id)
    fs.mkdirSync(dir, { recursive: true })
    fs.writeFileSync(path.join(dir, 'summary.json'), `${JSON.stringify({
      info: { id, cwd },
      generated_title: id,
      updated_at: updatedAt,
      last_active_at: lastActiveAt,
    })}\n`)
  }
  try {
    writeRow('old-window', '2026-11-07T14:21:43.068Z', '2026-11-03T16:21:20.521Z')
    writeRow('fresh', '2026-11-07T13:54:23.949Z', '2026-11-07T13:54:23.949Z')
    const listed = await listSessions({ sessionsRoot: root })
    assert.deepEqual(listed.map((row) => row.id), ['fresh', 'old-window'])
    assert.equal(listed[1].lastActionAt, '2026-11-03T16:21:20.521Z')
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})

test('a working session sorts ahead of a newer finished one', async () => {
  const older = '2026-11-03T06:30:05.435Z'
  const newer = '2026-11-03T06:30:38.494Z'
  const liveId = 'live-session'
  const doneId = 'done-session'
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-session-order-'))
  const cwd = path.join(root, 'project')
  function writeRow(id, updatedAt) {
    const dir = path.join(root, encodeURIComponent(cwd), id)
    fs.mkdirSync(dir, { recursive: true })
    fs.writeFileSync(path.join(dir, 'summary.json'), `${JSON.stringify({
      info: { id, cwd },
      generated_title: id,
      updated_at: updatedAt,
      last_active_at: updatedAt,
    })}\n`)
  }
  try {
    writeRow(liveId, older)
    writeRow(doneId, newer)
    assert.ok(compareSessionRows(
      { working: true, lastActionAt: older },
      { working: false, lastActionAt: newer },
    ) < 0)
    const listed = await listSessions({
      sessionsRoot: root,
      isWorking: (id) => id === liveId,
    })
    assert.deepEqual(listed.map((row) => row.id), [liveId, doneId])
    const bothLive = await listSessions({
      sessionsRoot: root,
      isWorking: () => true,
    })
    assert.deepEqual(bothLive.map((row) => row.id), [doneId, liveId])
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})

test('a plan, goal, or verification child is working only while its journal is fresh', async () => {
  const parentId = 'parent-session'
  const liveId = 'live-verifier'
  const staleId = 'stale-plan-writer'
  const doneId = 'done-plan-writer'
  const otherId = 'other-session'
  const parentTitle = 'Goal session'
  const liveAt = new Date(Date.now() - 10 * 60 * 1000).toISOString()
  const staleAt = '2026-10-01T00:00:00.000Z'
  const doneAt = new Date(Date.now() - 2 * 60 * 1000).toISOString()
  const otherAt = new Date(Date.now() - 60 * 1000).toISOString()
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-session-child-'))
  const cwd = path.join(root, 'project')
  const bucket = path.join(root, encodeURIComponent(cwd))
  function writeSummary(id, title, updatedAt) {
    const dir = path.join(bucket, id)
    fs.mkdirSync(dir, { recursive: true })
    fs.writeFileSync(path.join(dir, 'summary.json'), `${JSON.stringify({
      info: { id, cwd },
      generated_title: title,
      updated_at: updatedAt,
      last_active_at: updatedAt,
    })}\n`)
    return dir
  }
  try {
    const parentDir = writeSummary(parentId, parentTitle, staleAt)
    writeSummary(liveId, 'Adversarial verification', liveAt)
    writeSummary(staleId, 'Plan completeness review', staleAt)
    writeSummary(doneId, 'Goal plan writer', doneAt)
    writeSummary(otherId, 'Unrelated', otherAt)
    const children = path.join(parentDir, 'subagents')
    fs.mkdirSync(path.join(children, liveId), { recursive: true })
    fs.mkdirSync(path.join(children, staleId), { recursive: true })
    fs.mkdirSync(path.join(children, doneId), { recursive: true })
    fs.writeFileSync(path.join(children, doneId, 'output.json'), '{"output":"done"}\n')
    const listed = await listSessions({ sessionsRoot: root })
    const byId = Object.fromEntries(listed.map((row) => [row.id, row]))
    assert.equal(byId[liveId].working, true)
    assert.equal(byId[liveId].parentSessionId, parentId)
    assert.equal(byId[liveId].parentTitle, parentTitle)
    assert.equal(byId[staleId].working, false)
    assert.equal(byId[staleId].parentSessionId, parentId)
    assert.equal(byId[staleId].parentTitle, parentTitle)
    assert.equal(byId[doneId].working, false)
    assert.equal(byId[doneId].parentSessionId, parentId)
    assert.equal(byId[doneId].parentTitle, parentTitle)
    assert.equal(byId[otherId].working, false)
    assert.equal(byId[otherId].parentSessionId, '')
    assert.equal(byId[parentId].parentSessionId, '')
    assert.equal(listed[0].id, liveId)
    const phoneBusy = await listSessions({
      sessionsRoot: root,
      isWorking: (id) => id === doneId,
    })
    const finished = phoneBusy.find((row) => row.id === doneId)
    assert.equal(finished.working, true)
    assert.equal(finished.parentTitle, parentTitle)
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})
