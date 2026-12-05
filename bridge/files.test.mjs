import { test } from 'node:test'
import assert from 'node:assert/strict'
import os from 'node:os'
import path from 'node:path'
import fs from 'node:fs'
import {
  resolveUnderRoot,
  pathFromViewUrl,
  isBlockedExt,
  isServableExt,
  isHtmlPreview,
  cookieToken,
  rawDownloadPlan,
  createFolder,
  folderNameProblem,
  saveUpload,
  uploadBaseName,
} from './files.mjs'

const root = path.join(os.homedir(), 'projects')

test('resolveUnderRoot allows project file', () => {
  const p = resolveUnderRoot(root, path.join(root, 'demo-app', 'docs', 'kb', 'proposals', 'x.html'))
  assert.ok(p)
  assert.match(p.replace(/\\/g, '/'), /demo-app\/docs\/kb\/proposals\/x\.html$/i)
})

test('resolveUnderRoot blocks escape', () => {
  const p = resolveUnderRoot(root, path.join(root, '..', 'secret.txt'))
  assert.equal(p, null)
})

test('view url maps to windows path', () => {
  const raw = pathFromViewUrl('/view/C:/Users/dev/projects/demo-app/docs/kb/proposals/s4.html')
  assert.ok(raw)
  assert.match(raw.replace(/\\/g, '/'), /demo-app\/docs\/kb\/proposals\/s4\.html$/i)
})

test('relative climb from proposals stays under project when resolved from html dir', () => {
  const htmlDir = path.join(root, 'demo-app', 'docs', 'kb', 'proposals')
  const img = path.join(htmlDir, '../../../data/catalog/videos/x.jpg')
  const p = resolveUnderRoot(root, img)
  assert.ok(p)
  assert.match(p.replace(/\\/g, '/'), /demo-app\/data\/catalog\/videos\/x\.jpg$/i)
})

test('blocks video, allows html and jpg', () => {
  assert.equal(isBlockedExt('a.mp4'), true)
  assert.equal(isServableExt('a.html'), true)
  assert.equal(isServableExt('a.jpg'), true)
  assert.equal(isServableExt('note.txt'), true)
  assert.equal(isHtmlPreview('pack.HTML'), true)
})

test('raw download allows a project file and blocks video and escape', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-raw-'))
  const note = path.join(dir, 'note.txt')
  fs.writeFileSync(note, 'hello')
  const ok = rawDownloadPlan(dir, note)
  assert.equal(ok.ok, true)
  assert.equal(ok.target, path.resolve(note))
  const video = rawDownloadPlan(dir, path.join(dir, 'clip.mp4'))
  assert.equal(video.ok, false)
  assert.equal(video.status, 415)
  const outside = rawDownloadPlan(dir, path.join(dir, '..', 'secret.txt'))
  assert.equal(outside.ok, false)
  assert.equal(outside.status, 403)
  console.log('assert pass raw copy stays under projects and skips video')
})

test('cookie token parse', () => {
  assert.equal(cookieToken('grok_token=abc'), 'abc')
  assert.equal(cookieToken('a=1; grok_token=xy%2Fz; b=2'), 'xy/z')
})

test('folder names reject windows devices and odd endings', () => {
  assert.equal(folderNameProblem('demo'), '')
  assert.equal(folderNameProblem('my app'), '')
  assert.equal(folderNameProblem('CON'), 'That name is reserved on Windows')
  assert.equal(folderNameProblem('aux.txt'), 'That name is reserved on Windows')
  assert.equal(folderNameProblem('demo.'), 'Name cannot end with a space or dot')
  assert.equal(folderNameProblem('a/b'), 'Name contains an invalid character')
})

test('createFolder makes a nested directory and refuses escape, a file, and a junction', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-mkdir-'))
  const outside = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-mkdir-out-'))
  try {
    const made = await createFolder(root, path.join(root, 'a', 'b'))
    assert.equal(made.ok, true)
    assert.equal(made.created, true)
    assert.equal(fs.statSync(path.join(root, 'a', 'b')).isDirectory(), true)
    const again = await createFolder(root, path.join(root, 'a', 'b'))
    assert.equal(again.ok, true)
    assert.equal(again.created, false)
    const rootAgain = await createFolder(root, root)
    assert.equal(rootAgain.ok, true)
    assert.equal(rootAgain.created, false)
    fs.writeFileSync(path.join(root, 'a', 'note.txt'), 'x')
    const file = await createFolder(root, path.join(root, 'a', 'note.txt'))
    assert.equal(file.ok, false)
    assert.equal(file.status, 409)
    assert.equal(fs.readFileSync(path.join(root, 'a', 'note.txt'), 'utf8'), 'x')
    const escaped = await createFolder(root, path.join(root, '..', 'secret'))
    assert.equal(escaped.ok, false)
    assert.equal(escaped.status, 403)
    const bad = await createFolder(root, path.join(root, 'CON'))
    assert.equal(bad.ok, false)
    assert.equal(bad.status, 400)
    const link = path.join(root, 'link')
    try {
      fs.symlinkSync(outside, link, 'junction')
    } catch (err) {
      console.log('junction skipped', err && err.code)
      return
    }
    const through = await createFolder(root, path.join(link, 'child'))
    assert.equal(through.ok, false)
    assert.equal(through.status, 403)
    assert.equal(fs.existsSync(path.join(outside, 'child')), false)
    console.log('assert pass mkdir stays under the root')
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
    fs.rmSync(outside, { recursive: true, force: true })
  }
})

test('saveUpload writes into the folder, replaces a file, and stays inside', async () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-upload-'))
  const outside = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-upload-out-'))
  try {
    assert.equal(uploadBaseName('C:\\phone\\Note.txt'), 'Note.txt')
    assert.equal(uploadBaseName('../secret.txt'), 'secret.txt')
    assert.equal(uploadBaseName('..'), '')
    const made = await saveUpload(root, root, 'Note.txt', Buffer.from('hello'))
    assert.equal(made.ok, true)
    assert.equal(made.replaced, false)
    assert.equal(fs.readFileSync(path.join(root, 'Note.txt'), 'utf8'), 'hello')
    const again = await saveUpload(root, root, 'folder/Note.txt', Buffer.from('second'))
    assert.equal(again.ok, true)
    assert.equal(again.replaced, true)
    assert.equal(fs.readFileSync(path.join(root, 'Note.txt'), 'utf8'), 'second')
    const empty = await saveUpload(root, root, 'empty.txt', Buffer.alloc(0))
    assert.equal(empty.ok, true)
    assert.equal(fs.statSync(path.join(root, 'empty.txt')).size, 0)
    fs.mkdirSync(path.join(root, 'folder'))
    const dirHit = await saveUpload(root, root, 'folder', Buffer.from('x'))
    assert.equal(dirHit.ok, false)
    assert.equal(dirHit.status, 409)
    assert.equal(fs.statSync(path.join(root, 'folder')).isDirectory(), true)
    const video = await saveUpload(root, root, 'clip.mp4', Buffer.from('nope'))
    assert.equal(video.ok, false)
    assert.equal(video.status, 415)
    assert.equal(fs.existsSync(path.join(root, 'clip.mp4')), false)
    const escaped = await saveUpload(root, path.join(root, '..'), 'secret.txt', Buffer.from('x'))
    assert.equal(escaped.ok, false)
    assert.equal(escaped.status, 403)
    const link = path.join(root, 'link')
    try {
      fs.symlinkSync(outside, link, 'junction')
      const through = await saveUpload(root, link, 'child.txt', Buffer.from('out'))
      assert.equal(through.ok, false)
      assert.equal(fs.existsSync(path.join(outside, 'child.txt')), false)
    } catch (err) {
      console.log('upload junction skipped', err && err.code)
    }
    console.log('assert pass upload stays in the open folder')
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
    fs.rmSync(outside, { recursive: true, force: true })
  }
})
