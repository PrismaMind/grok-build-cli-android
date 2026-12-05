/**
 * Folder order for the new-session picker.
 * A folder that holds a session uses that session's last action.
 * A folder with no session uses the newest file inside it.
 * That file walk is remembered. A later open uses the remembered time
 * at once. A walk older than a minute runs again in the background.
 */
import { spawn } from 'node:child_process'
import fs from 'node:fs'
import fsp from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { SKIP_DIR_NAMES, skipDirName } from './files.mjs'
import { listSessions } from './sessions.mjs'

const ALL_SESSIONS = 100000
const FILE_STAT_BATCH = 48
const CLOCK_CACHE_MS = 3000
const FILE_ACTIVITY_REFRESH_MS = 60_000
const MTIME_SCRIPT = fileURLToPath(new URL('./folder-mtime.py', import.meta.url))
let clockCache = { root: '', at: 0, rows: [] }

function activityKey(value) {
  const raw = String(value || '').trim()
  if (!raw) return ''
  return path.resolve(raw).replace(/[\\/]+$/, '').toLowerCase()
}

/** True when the session cwd is the folder or a directory inside it. */
export function sessionInFolder(folder, cwd) {
  const base = activityKey(folder)
  const target = activityKey(cwd)
  if (!base || !target) return false
  if (target === base) return true
  return target.startsWith(`${base}${path.sep}`)
}

/**
 * Latest session clock for this folder, or null when no session cwd is here.
 * Zero means a session is here and its clock is missing.
 */
export function sessionActivityMs(folder, sessions) {
  let seen = false
  let best = 0
  for (const row of sessions || []) {
    if (!sessionInFolder(folder, row?.cwd)) continue
    seen = true
    const at = Number(row.atMs)
    if (Number.isFinite(at) && at > best) best = at
  }
  return seen ? Math.trunc(best) : null
}

export function orderByFolderActivity(entries) {
  const dirs = []
  const files = []
  for (const entry of entries) {
    if (entry.dir) dirs.push(entry)
    else files.push(entry)
  }
  dirs.sort((a, b) => {
    const byTime = (b.activityMs || 0) - (a.activityMs || 0)
    if (byTime !== 0) return byTime
    return a.name.localeCompare(b.name)
  })
  files.sort((a, b) => a.name.localeCompare(b.name))
  return [...dirs, ...files]
}

/** Newest ordinary file under dir. Heavy tool directories do not count. */
export async function newestFileMtime(root) {
  let best = 0
  const pending = [root]
  while (pending.length) {
    const dir = pending.pop()
    let listed
    try {
      listed = await fsp.readdir(dir, { withFileTypes: true })
    } catch {
      continue
    }
    const files = []
    for (const entry of listed) {
      if (entry.isSymbolicLink()) continue
      const full = path.join(dir, entry.name)
      if (entry.isDirectory()) {
        if (SKIP_DIR_NAMES.has(entry.name)) continue
        pending.push(full)
        continue
      }
      if (entry.isFile()) files.push(full)
    }
    for (let i = 0; i < files.length; i += FILE_STAT_BATCH) {
      const slice = files.slice(i, i + FILE_STAT_BATCH)
      const stats = await Promise.all(slice.map((file) => fsp.stat(file).catch(() => null)))
      for (const st of stats) {
        if (st && st.mtimeMs > best) best = st.mtimeMs
      }
    }
  }
  return Math.trunc(best)
}

async function sessionClocks(sessionsRoot) {
  const now = Date.now()
  if (clockCache.root === sessionsRoot && now - clockCache.at < CLOCK_CACHE_MS) return clockCache.rows
  const rows = await listSessions({ sessionsRoot, limit: ALL_SESSIONS })
  const clocks = rows
    .filter((row) => row.cwd)
    .map((row) => ({ cwd: row.cwd, atMs: Date.parse(row.lastActionAt) }))
  clockCache = { root: sessionsRoot, at: now, rows: clocks }
  return clocks
}

function pythonFileMtimes(roots) {
  return new Promise((resolve, reject) => {
    const child = spawn('python', [MTIME_SCRIPT], { windowsHide: true, stdio: ['pipe', 'pipe', 'pipe'] })
    let out = ''
    let err = ''
    const timer = setTimeout(() => {
      child.kill()
      reject(new Error('folder mtime timed out'))
    }, 20000)
    child.stdout.setEncoding('utf8')
    child.stderr.setEncoding('utf8')
    child.stdout.on('data', (chunk) => { out += chunk })
    child.stderr.on('data', (chunk) => { err += chunk })
    child.on('error', (error) => {
      clearTimeout(timer)
      reject(error)
    })
    child.on('close', (code) => {
      clearTimeout(timer)
      if (code !== 0) {
        reject(new Error(err.trim() || `python exited ${code}`))
        return
      }
      try {
        const parsed = JSON.parse(out)
        if (!Array.isArray(parsed) || parsed.length !== roots.length) {
          reject(new Error('folder mtime payload'))
          return
        }
        resolve(parsed.map((value) => Math.trunc(Number(value) || 0)))
      } catch (error) {
        reject(error)
      }
    })
    child.stdin.end(JSON.stringify({ skip: [...SKIP_DIR_NAMES], roots }))
  })
}

/** One mtime per root. Python scandir when it runs, otherwise a Node walk. */
export async function newestFileMtimes(roots) {
  if (!roots.length) return []
  try {
    return await pythonFileMtimes(roots)
  } catch (error) {
    console.error('folder mtime fell back to node', error.message || error)
    const times = []
    for (const root of roots) times.push(await newestFileMtime(root))
    return times
  }
}

/** In-memory file times, optionally loaded from and written back to disk. */
export function createFolderActivityCache(file = '') {
  const cache = {
    file: String(file || ''),
    entries: new Map(),
    chain: Promise.resolve(),
    refreshQueued: false,
    refreshPaths: new Map(),
  }
  loadFolderActivityCache(cache)
  return cache
}

/** Resolves when a remembered walk that is already running has finished. */
export function folderActivityDone(cache) {
  return cache.chain
}

function loadFolderActivityCache(cache) {
  if (!cache.file) return
  let parsed
  try {
    parsed = JSON.parse(fs.readFileSync(cache.file, 'utf8'))
  } catch {
    return
  }
  const folders = parsed?.folders
  if (!folders || typeof folders !== 'object') return
  for (const [key, row] of Object.entries(folders)) {
    const ms = Number(row?.ms)
    const at = Number(row?.at)
    if (!key || !Number.isFinite(ms) || !Number.isFinite(at)) continue
    cache.entries.set(key, { ms: Math.trunc(ms), at, path: String(row?.path || '') })
  }
}

function enqueueFolderWalk(cache, work) {
  const job = cache.chain.then(work)
  cache.chain = job.then(() => {}, () => {})
  return job
}

async function persistFolderActivity(cache) {
  if (!cache.file) return
  const folders = {}
  for (const [key, row] of cache.entries) {
    folders[key] = { ms: row.ms, at: row.at, path: row.path }
  }
  const text = JSON.stringify({ v: 1, folders })
  const tmp = `${cache.file}.tmp`
  try {
    await fsp.writeFile(tmp, text)
    try {
      await fsp.rename(tmp, cache.file)
    } catch {
      await fsp.writeFile(cache.file, text)
      await fsp.rm(tmp, { force: true })
    }
  } catch (error) {
    console.error('folder activity cache', error.message || error)
  }
}

async function rememberWalk(cache, roots) {
  const times = await newestFileMtimes(roots)
  const now = Date.now()
  roots.forEach((root, index) => {
    cache.entries.set(activityKey(root), {
      ms: Math.trunc(times[index]) || 0,
      at: now,
      path: root,
    })
  })
  await persistFolderActivity(cache)
}

function refreshLater(cache, roots, refreshMs) {
  for (const root of roots) cache.refreshPaths.set(activityKey(root), root)
  if (cache.refreshQueued) return
  cache.refreshQueued = true
  enqueueFolderWalk(cache, async () => {
    cache.refreshQueued = false
    const batch = [...cache.refreshPaths.values()]
    cache.refreshPaths.clear()
    const now = Date.now()
    const due = batch.filter((root) => {
      const hit = cache.entries.get(activityKey(root))
      return !hit || now - hit.at >= refreshMs
    })
    if (due.length) await rememberWalk(cache, due)
  }).catch((error) => {
    console.error('folder activity refresh', error.message || error)
  })
}

async function assignFileActivity(entries, sessions, cache, refreshMs) {
  const missing = []
  const stale = []
  const now = Date.now()
  for (const entry of entries) {
    if (!entry.dir) continue
    const fromSession = sessionActivityMs(entry.path, sessions)
    if (fromSession != null) {
      entry.activityMs = fromSession
      continue
    }
    const hit = cache.entries.get(activityKey(entry.path))
    if (!hit) {
      missing.push(entry)
      continue
    }
    entry.activityMs = hit.ms
    if (now - hit.at >= refreshMs) stale.push(entry.path)
  }
  if (missing.length) {
    await enqueueFolderWalk(cache, async () => {
      const pending = missing
        .map((entry) => entry.path)
        .filter((root) => !cache.entries.has(activityKey(root)))
      if (pending.length) await rememberWalk(cache, pending)
    })
    for (const entry of missing) {
      entry.activityMs = cache.entries.get(activityKey(entry.path))?.ms || 0
    }
  }
  if (stale.length) refreshLater(cache, stale, refreshMs)
}

export async function applyFolderActivity(entries, sessionsRoot, cache = null, options = {}) {
  const sessions = await sessionClocks(sessionsRoot)
  if (!cache) {
    const pending = []
    for (const entry of entries) {
      if (!entry.dir) continue
      const fromSession = sessionActivityMs(entry.path, sessions)
      if (fromSession == null) pending.push(entry)
      else entry.activityMs = fromSession
    }
    const times = await newestFileMtimes(pending.map((entry) => entry.path))
    pending.forEach((entry, index) => {
      entry.activityMs = times[index] || 0
    })
    return orderByFolderActivity(entries)
  }
  await assignFileActivity(entries, sessions, cache, options.refreshMs ?? FILE_ACTIVITY_REFRESH_MS)
  return orderByFolderActivity(entries)
}

/** Fills the cache for the folders the new-session screen opens first. */
export async function warmFolderActivity(projectsDir, sessionsRoot, cache) {
  let names
  try {
    names = await fsp.readdir(projectsDir, { withFileTypes: true })
  } catch (error) {
    console.error('folder activity warm', error.message || error)
    return
  }
  const entries = []
  for (const entry of names) {
    if (!entry.isDirectory() || skipDirName(entry.name)) continue
    entries.push({ name: entry.name, path: path.join(projectsDir, entry.name), dir: true })
  }
  try {
    await applyFolderActivity(entries, sessionsRoot, cache)
  } catch (error) {
    console.error('folder activity warm', error.message || error)
  }
}
