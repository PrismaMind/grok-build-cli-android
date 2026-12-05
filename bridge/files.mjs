/**
 * Sandboxed file preview for the phone APK.
 * Serves HTML/images/json under ~/projects so relative img src and canvas JS work.
 * Folder create stays under the same root.
 */
import fsp from 'node:fs/promises'
import path from 'node:path'

export const SKIP_DIR_NAMES = new Set([
  '.git',
  'node_modules',
  '__pycache__',
  '.gradle',
  '.idea',
  '.kotlin',
  'build',
])

const PREVIEW_EXT = new Set([
  '.html',
  '.htm',
  '.css',
  '.js',
  '.mjs',
  '.json',
  '.jpg',
  '.jpeg',
  '.png',
  '.gif',
  '.webp',
  '.svg',
  '.ico',
  '.txt',
  '.md',
])

export const BLOCKED_EXT = new Set([
  '.mp4',
  '.mkv',
  '.webm',
  '.avi',
  '.mov',
  '.zip',
  '.7z',
  '.exe',
  '.dll',
  '.apk',
])

const TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.htm': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.gif': 'image/gif',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml',
  '.ico': 'image/x-icon',
  '.txt': 'text/plain; charset=utf-8',
  '.md': 'text/plain; charset=utf-8',
}

export function normalizeFsPath(p) {
  return path.resolve(String(p || '')).replace(/\\/g, '/')
}

export function resolveUnderRoot(root, requested) {
  const rootR = path.resolve(root)
  const target = path.resolve(requested)
  const rootCmp = rootR.replace(/\\/g, '/').toLowerCase()
  const tgtCmp = target.replace(/\\/g, '/').toLowerCase()
  if (tgtCmp === rootCmp) return target
  const prefix = rootCmp.endsWith('/') ? rootCmp : `${rootCmp}/`
  if (!tgtCmp.startsWith(prefix)) return null
  return target
}

export function pathFromViewUrl(pathname) {
  if (!pathname.startsWith('/view/')) return null
  let rest = pathname.slice('/view/'.length)
  try {
    rest = decodeURIComponent(rest)
  } catch {
    /* keep */
  }
  if (!rest) return null
  return rest.replace(/\//g, path.sep)
}

export function contentTypeFor(filePath) {
  const ext = path.extname(filePath).toLowerCase()
  return TYPES[ext] || 'application/octet-stream'
}

export function isBlockedExt(filePath) {
  return BLOCKED_EXT.has(path.extname(filePath).toLowerCase())
}

export const RAW_MAX_BYTES = 64 * 1024 * 1024

/** Raw bytes for a phone copy. Preview rules stay on /view/. Videos stay blocked. */
export function rawDownloadPlan(root, requested) {
  const target = resolveUnderRoot(root, String(requested || ''))
  if (!target) return { ok: false, status: 403, error: 'path outside projects' }
  if (isBlockedExt(target)) return { ok: false, status: 415, error: 'media not served' }
  return { ok: true, target }
}

export function isServableExt(filePath) {
  const ext = path.extname(filePath).toLowerCase()
  if (BLOCKED_EXT.has(ext)) return false
  if (PREVIEW_EXT.has(ext)) return true
  return false
}

export function isHtmlPreview(filePath) {
  const ext = path.extname(filePath).toLowerCase()
  return ext === '.html' || ext === '.htm'
}

export function cookieToken(cookieHeader) {
  const cookie = String(cookieHeader || '')
  const m = cookie.match(/(?:^|;\s*)grok_token=([^;]+)/)
  if (!m) return ''
  try {
    return decodeURIComponent(m[1])
  } catch {
    return m[1]
  }
}

export function skipDirName(name) {
  return SKIP_DIR_NAMES.has(name) || name.startsWith('.')
}

const RESERVED_FOLDER = /^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\..*)?$/i

/** Empty string means the name is usable as one path segment. */
export function folderNameProblem(name) {
  const n = String(name ?? '')
  if (!n || n === '.' || n === '..') return 'Invalid folder name'
  if (n.endsWith(' ') || n.endsWith('.')) return 'Name cannot end with a space or dot'
  if (/[<>:"|?*\\/\u0000-\u001f]/.test(n)) return 'Name contains an invalid character'
  if (n.length > 255) return 'Name is too long'
  if (RESERVED_FOLDER.test(n)) return 'That name is reserved on Windows'
  return ''
}

function folderFail(status, error) {
  return { ok: false, status, error }
}

function sameFolderPath(a, b) {
  const left = path.resolve(String(a || '')).replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase()
  const right = path.resolve(String(b || '')).replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase()
  return left === right
}

/** Lexical plan. Does not touch the disk. */
export function mkdirPlan(root, requested) {
  const raw = String(requested ?? '').trim()
  if (!raw || raw.includes('\0')) return folderFail(400, 'Enter a path')
  if (raw.startsWith('\\\\') || raw.startsWith('//')) {
    return folderFail(403, 'Path is outside the projects folder')
  }
  const target = resolveUnderRoot(root, raw)
  if (!target) return folderFail(403, 'Path is outside the projects folder')
  const rootResolved = path.resolve(root)
  if (sameFolderPath(target, rootResolved)) {
    return { ok: true, status: 200, target, create: false }
  }
  const parts = path.relative(rootResolved, target).split(/[\\/]/).filter((part) => part.length > 0)
  if (!parts.length || parts.length > 40) return folderFail(400, 'Enter a path')
  for (const part of parts) {
    const problem = folderNameProblem(part)
    if (problem) return folderFail(400, problem)
  }
  return { ok: true, status: 200, target, create: true }
}

async function removeCreated(io, dirs) {
  for (let i = dirs.length - 1; i >= 0; i -= 1) {
    try {
      await io.rmdir(dirs[i])
    } catch {
      /* leave a directory we could not remove */
    }
  }
}

/**
 * Create a directory under root. An existing directory is success with created false.
 * A symlink or junction that leaves root is refused, and anything this call created on the way out is removed.
 */
export async function createFolder(root, requested, io = fsp) {
  const plan = mkdirPlan(root, requested)
  if (!plan.ok) return plan
  if (!plan.create) {
    try {
      const st = await io.stat(plan.target)
      if (!st.isDirectory()) return folderFail(409, 'A file already exists at that path')
    } catch {
      return folderFail(500, 'Failed to create folder')
    }
    return { ok: true, status: 200, path: plan.target, created: false }
  }
  try {
    return await createPlannedFolder(root, plan, io)
  } catch (err) {
    console.error('mkdir', err && err.code ? err.code : err)
    return folderFail(500, 'Failed to create folder')
  }
}

async function createPlannedFolder(root, plan, io) {
  const rootResolved = path.resolve(root)
  let cursor = plan.target
  const missing = []
  while (!sameFolderPath(cursor, rootResolved)) {
    let st
    try {
      st = await io.lstat(cursor)
    } catch (err) {
      if (err && err.code === 'ENOENT') {
        missing.unshift(path.basename(cursor))
        const parent = path.dirname(cursor)
        if (parent === cursor) return folderFail(403, 'Path is outside the projects folder')
        cursor = parent
        continue
      }
      throw err
    }
    if (st.isSymbolicLink()) return folderFail(403, 'Path is outside the projects folder')
    if (!st.isDirectory()) return folderFail(409, 'A file already exists at that path')
    break
  }
  const realRoot = await io.realpath(rootResolved)
  const realCursor = await io.realpath(cursor)
  if (!resolveUnderRoot(realRoot, realCursor)) return folderFail(403, 'Path is outside the projects folder')
  if (!missing.length) {
    return { ok: true, status: 200, path: plan.target, created: false }
  }
  const made = []
  let dir = cursor
  let created = false
  for (let i = 0; i < missing.length; i += 1) {
    dir = path.join(dir, missing[i])
    const leaf = i === missing.length - 1
    try {
      await io.mkdir(dir)
      made.push(dir)
      if (leaf) created = true
    } catch (err) {
      if (!err || err.code !== 'EEXIST') throw err
    }
    const st = await io.lstat(dir)
    if (st.isSymbolicLink()) {
      await removeCreated(io, made)
      return folderFail(403, 'Path is outside the projects folder')
    }
    if (!st.isDirectory()) {
      await removeCreated(io, made)
      return folderFail(409, 'A file already exists at that path')
    }
    const real = await io.realpath(dir)
    if (!resolveUnderRoot(realRoot, real)) {
      await removeCreated(io, made)
      return folderFail(403, 'Path is outside the projects folder')
    }
  }
  return { ok: true, status: 200, path: plan.target, created }
}

/** Last path segment only. Empty string means the name must not be written. */
export function uploadBaseName(fileName) {
  const parts = String(fileName ?? '').replace(/\\/g, '/').split('/').filter((part) => part.length > 0)
  const name = (parts.pop() || '').trim()
  if (folderNameProblem(name)) return ''
  return name
}

/** Lexical plan for one file landing in dir. Does not touch the disk. */
export function uploadPlan(root, dir, fileName) {
  const rawDir = String(dir ?? '').trim()
  if (!rawDir) return folderFail(400, 'Enter a folder')
  const folder = resolveUnderRoot(root, rawDir)
  if (!folder) return folderFail(403, 'Path is outside the projects folder')
  const name = uploadBaseName(fileName)
  if (!name) return folderFail(400, 'Invalid file name')
  if (isBlockedExt(name)) return folderFail(415, 'That file type is not allowed for upload')
  const target = path.join(folder, name)
  if (!resolveUnderRoot(root, target)) return folderFail(403, 'Path is outside the projects folder')
  return { ok: true, status: 200, target, name, dir: folder }
}

/**
 * Write one uploaded file into dir. An existing file is replaced. A directory or a link is not.
 * The bytes never land outside root, including when dir is a junction that leaves it.
 */
export async function saveUpload(root, dir, fileName, body, io = fsp) {
  const plan = uploadPlan(root, dir, fileName)
  if (!plan.ok) return plan
  const buf = Buffer.isBuffer(body) ? body : Buffer.from(body ?? [])
  if (buf.length > RAW_MAX_BYTES) return folderFail(413, 'File is too large')
  let rootReal
  let dirReal
  try {
    rootReal = await io.realpath(path.resolve(root))
    dirReal = await io.realpath(plan.dir)
  } catch {
    return folderFail(500, 'Upload failed')
  }
  if (!resolveUnderRoot(rootReal, dirReal)) return folderFail(403, 'Path is outside the projects folder')
  let existing = null
  try {
    existing = await io.lstat(plan.target)
  } catch (err) {
    if (!err || err.code !== 'ENOENT') return folderFail(500, 'Upload failed')
  }
  if (existing && (existing.isSymbolicLink() || !existing.isFile())) {
    return folderFail(409, 'A folder already exists at that path')
  }
  const tmp = path.join(plan.dir, `.${plan.name}.${process.pid}.${Date.now()}.uploading`)
  if (!resolveUnderRoot(root, tmp)) return folderFail(403, 'Path is outside the projects folder')
  try {
    await io.writeFile(tmp, buf, { flag: 'wx' })
    const realTmp = await io.realpath(tmp)
    if (!resolveUnderRoot(rootReal, realTmp)) {
      await io.unlink(tmp).catch(() => {})
      return folderFail(403, 'Path is outside the projects folder')
    }
    if (existing) await io.unlink(plan.target)
    await io.rename(tmp, plan.target)
    const realFinal = await io.realpath(plan.target)
    if (!resolveUnderRoot(rootReal, realFinal)) {
      await io.unlink(plan.target).catch(() => {})
      return folderFail(403, 'Path is outside the projects folder')
    }
    return {
      ok: true,
      status: 200,
      path: plan.target,
      name: plan.name,
      bytes: buf.length,
      replaced: Boolean(existing),
    }
  } catch (err) {
    await io.unlink(tmp).catch(() => {})
    console.error('upload', err && err.code ? err.code : err)
    return folderFail(500, 'Upload failed')
  }
}
