import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import {
  applyFolderActivity,
  createFolderActivityCache,
  folderActivityDone,
  newestFileMtime,
  sessionActivityMs,
  sessionInFolder,
} from './folder-activity.mjs'

const OLDER = new Date('2026-01-01T00:00:00Z')
const NEWER = new Date('2026-06-01T00:00:00Z')
const SESSION = new Date('2026-08-01T00:00:00Z')
const NEWEST = new Date('2026-09-01T00:00:00Z')

function touch(file, when) {
  fs.mkdirSync(path.dirname(file), { recursive: true })
  fs.writeFileSync(file, 'x')
  fs.utimesSync(file, when, when)
}

test('a session counts in its own folder and in a parent, not in a sibling', () => {
  const root = path.join(os.tmpdir(), 'proj')
  const alpha = path.join(root, 'alpha')
  const beta = path.join(root, 'alphabet')
  assert.equal(sessionInFolder(alpha, alpha), true)
  assert.equal(sessionInFolder(alpha, path.join(alpha, 'src')), true)
  assert.equal(sessionInFolder(alpha, `${alpha}\\`), true)
  assert.equal(sessionInFolder(alpha, alpha.replace(/\\/g, '/')), true)
  assert.equal(sessionInFolder(alpha.toUpperCase(), alpha.toLowerCase()), true)
  assert.equal(sessionInFolder(alpha, beta), false)
  assert.equal(sessionInFolder(alpha, root), false)
  assert.equal(sessionInFolder(alpha, ''), false)
})

test('session clock stays even when a file inside is newer', () => {
  const folder = 'C:\\work\\alpha'
  assert.equal(sessionActivityMs(folder, [
    { cwd: folder, atMs: 100 },
    { cwd: `${folder}\\src`, atMs: 300 },
    { cwd: 'C:\\work\\beta', atMs: 900 },
  ]), 300)
  assert.equal(sessionActivityMs(folder, []), null)
  assert.equal(sessionActivityMs(folder, [{ cwd: folder, atMs: Number.NaN }]), 0)
})

test('folders follow session time, then the newest real file', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-folder-activity-'))
  const sessions = path.join(root, 'sessions')
  const projects = path.join(root, 'projects')
  const alpha = path.join(projects, 'alpha')
  const beta = path.join(projects, 'beta')
  const gamma = path.join(projects, 'gamma')
  const delta = path.join(projects, 'delta')
  const gammaChild = path.join(gamma, 'pkg')
  try {
    touch(path.join(alpha, 'src', 'Late.java'), NEWEST)
    touch(path.join(beta, 'src', 'Mid.txt'), NEWER)
    touch(path.join(beta, 'README.md'), OLDER)
    touch(path.join(gamma, 'old.txt'), OLDER)
    fs.mkdirSync(path.join(gamma, 'build'), { recursive: true })
    touch(path.join(gamma, 'build', 'out.txt'), NEWEST)
    touch(path.join(delta, 'src', 'Real.txt'), OLDER)
    touch(path.join(delta, 'node_modules', 'dep', 'later.js'), NEWEST)
    fs.mkdirSync(path.join(projects, 'empty'))

    writeSession(sessions, alpha, '01sprint8-0000-4000-8000-00000000000a', OLDER.toISOString())
    writeSession(sessions, gammaChild, '01sprint8-0000-4000-8000-00000000000b', SESSION.toISOString())

    const ordered = await applyFolderActivity([
      { name: 'beta', path: beta, dir: true },
      { name: 'notes.txt', path: path.join(projects, 'notes.txt'), dir: false },
      { name: 'delta', path: delta, dir: true },
      { name: 'alpha', path: alpha, dir: true },
      { name: 'gamma', path: gamma, dir: true },
      { name: 'empty', path: path.join(projects, 'empty'), dir: true },
    ], sessions)

    assert.deepEqual(
      ordered.map((entry) => entry.name),
      ['gamma', 'beta', 'alpha', 'delta', 'empty', 'notes.txt'],
    )
    assert.equal(ordered.find((entry) => entry.name === 'alpha').activityMs, OLDER.getTime())
    assert.equal(ordered.find((entry) => entry.name === 'beta').activityMs, NEWER.getTime())
    assert.equal(ordered.find((entry) => entry.name === 'gamma').activityMs, SESSION.getTime())
    assert.equal(ordered.find((entry) => entry.name === 'delta').activityMs, OLDER.getTime())
    assert.equal(ordered.find((entry) => entry.name === 'empty').activityMs, 0)
    assert.equal(await newestFileMtime(delta), OLDER.getTime())
    assert.equal(await newestFileMtime(beta), NEWER.getTime())
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})

test('a remembered file walk is reused until a later walk replaces it', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-folder-cache-'))
  const sessions = path.join(root, 'sessions')
  const projects = path.join(root, 'projects')
  const kept = path.join(projects, 'kept')
  const fresh = path.join(projects, 'fresh')
  const cacheFile = path.join(root, 'cache.json')
  try {
    touch(path.join(kept, 'note.txt'), OLDER)
    touch(path.join(fresh, 'note.txt'), OLDER)
    fs.writeFileSync(cacheFile, '{')
    const cache = createFolderActivityCache(cacheFile)
    const first = await applyFolderActivity([
      { name: 'kept', path: kept, dir: true },
      { name: 'fresh', path: fresh, dir: true },
    ], sessions, cache)
    assert.equal(first.find((entry) => entry.name === 'kept').activityMs, OLDER.getTime())

    touch(path.join(kept, 'note.txt'), NEWEST)
    touch(path.join(fresh, 'note.txt'), NEWEST)
    const cached = await applyFolderActivity([
      { name: 'kept', path: kept, dir: true },
      { name: 'fresh', path: fresh, dir: true },
    ], sessions, cache)
    assert.equal(cached.find((entry) => entry.name === 'kept').activityMs, OLDER.getTime())

    const loaded = createFolderActivityCache(cacheFile)
    const fromDisk = await applyFolderActivity([
      { name: 'kept', path: kept, dir: true },
    ], sessions, loaded)
    assert.equal(fromDisk[0].activityMs, OLDER.getTime())

    const stale = await applyFolderActivity([
      { name: 'kept', path: kept, dir: true },
      { name: 'fresh', path: fresh, dir: true },
    ], sessions, loaded, { refreshMs: 0 })
    assert.equal(stale.find((entry) => entry.name === 'kept').activityMs, OLDER.getTime())
    await folderActivityDone(loaded)
    const refreshed = await applyFolderActivity([
      { name: 'kept', path: kept, dir: true },
      { name: 'fresh', path: fresh, dir: true },
    ], sessions, loaded)
    assert.equal(refreshed.find((entry) => entry.name === 'kept').activityMs, NEWEST.getTime())
    assert.equal(refreshed.find((entry) => entry.name === 'fresh').activityMs, NEWEST.getTime())

    const sessionsLater = path.join(root, 'sessions-later')
    writeSession(sessionsLater, kept, '01sprint8-0000-4000-8000-00000000000c', SESSION.toISOString())
    const withSession = await applyFolderActivity([
      { name: 'kept', path: kept, dir: true },
    ], sessionsLater, loaded)
    assert.equal(withSession[0].activityMs, SESSION.getTime())
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
  }
})

function writeSession(sessionsRoot, cwd, id, updatedAt) {
  const dir = path.join(sessionsRoot, encodeURIComponent(cwd), id)
  fs.mkdirSync(dir, { recursive: true })
  fs.writeFileSync(path.join(dir, 'summary.json'), `${JSON.stringify({
    info: { id, cwd },
    updated_at: updatedAt,
    last_active_at: updatedAt,
  })}\n`)
}
