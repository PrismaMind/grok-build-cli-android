/**
 * Session list row, manual rename, and confirmed delete.
 * The short line is last_turn_summary. Swipe does not remove a session.
 * Delete removes the session directory only after confirm is true.
 */
import fsp from 'node:fs/promises'
import path from 'node:path'

const SESSION_ID = /^[A-Za-z0-9][A-Za-z0-9._-]{0,80}$/
/** A child with no output.json is still running only while its journal is this fresh. */
const SUBAGENT_RUNNING_MS = 15 * 60 * 1000

export function rowGesture(action) {
  switch (String(action || '')) {
    case 'tap':
      return { open: true, rename: false, confirmDelete: false, remove: false }
    case 'longPress':
      return { open: false, rename: true, confirmDelete: false, remove: false }
    case 'delete':
      return { open: false, rename: false, confirmDelete: true, remove: false }
    case 'swipe':
      return { open: false, rename: false, confirmDelete: false, remove: false }
    default:
      return { open: false, rename: false, confirmDelete: false, remove: false }
  }
}

/** Ultra-short latest turn. Never session_summary and never last_recap. */
export function shortTurnLine(summary) {
  if (!summary || typeof summary !== 'object') return ''
  return String(summary.last_turn_summary ?? '').trim()
}

function stampMillis(value) {
  const ms = Date.parse(String(value || ''))
  return Number.isFinite(ms) ? ms : Number.NEGATIVE_INFINITY
}

/**
 * A live phone turn stays ahead of a finished row, even when its journal
 * stamp is older. A desktop window alone does not move the row.
 */
export function compareSessionRows(a, b) {
  const live = Number(b.working === true) - Number(a.working === true)
  if (live) return live
  return stampMillis(b.lastActionAt || b.updatedAt) - stampMillis(a.lastActionAt || a.updatedAt)
}

/**
 * Later of the last turn and the journal file.
 * updated_at is only the fallback when both are missing. Grok rewrites it
 * when the git commit in the folder changes, and that must not move an old
 * session up. Created time is not a candidate.
 */
export function lastActionStamp({ updatedAt = '', lastActiveAt = '', journalAt = '' } = {}) {
  const conversation = [lastActiveAt, journalAt]
    .map((value) => String(value || '').trim())
    .filter(Boolean)
  if (conversation.length) {
    return conversation.reduce((best, cur) => (stampMillis(cur) >= stampMillis(best) ? cur : best))
  }
  return String(updatedAt || '').trim()
}

function normalizePath(p) {
  return String(p || '').replace(/\//g, '\\').replace(/\\+$/, '').toLowerCase()
}

function isSessionId(id) {
  return SESSION_ID.test(String(id || ''))
}

function insideRoot(root, target) {
  const base = path.resolve(root)
  const full = path.resolve(target)
  if (full.toLowerCase() === base.toLowerCase()) return false
  const prefix = base.endsWith(path.sep) ? base : base + path.sep
  return full.toLowerCase().startsWith(prefix.toLowerCase())
}

async function journalStamp(dir) {
  try {
    const st = await fsp.stat(path.join(dir, 'updates.jsonl'))
    return st.mtime.toISOString()
  } catch {
    return ''
  }
}

function rowFromSummary(summary, dirName, isActive, isWorking, journalAt) {
  const info = summary.info || {}
  const id = info.id || dirName
  const sessionCwd = info.cwd || ''
  const title = summary.generated_title || summary.session_summary || dirName
  const turn = shortTurnLine(summary)
  const updatedAt = summary.updated_at || summary.last_active_at || ''
  const lastActionAt = lastActionStamp({
    updatedAt: summary.updated_at || '',
    lastActiveAt: summary.last_active_at || '',
    journalAt,
  }) || updatedAt
  return {
    id,
    cwd: sessionCwd,
    title,
    summary: summary.session_summary || '',
    lastTurnSummary: turn,
    shortLine: turn,
    model: summary.current_model_id || '',
    effort: typeof summary.reasoning_effort === 'string' ? summary.reasoning_effort.trim() : '',
    createdAt: summary.created_at || '',
    updatedAt,
    lastActionAt,
    messages: summary.num_chat_messages || summary.num_messages || 0,
    folder: sessionCwd ? path.basename(sessionCwd) : '',
    active: isActive(id) === true,
    working: isWorking(id) === true,
    titleIsManual: summary.title_is_manual === true,
    parentSessionId: '',
    parentTitle: '',
  }
}

/**
 * A child under <session>/subagents/<id> is still running until output.json
 * appears. Plan, goal, and verification children use that same folder.
 * A missing folder is no children. Any other read error is not a live run.
 */
async function subagentLinks(sessionDir, parentId) {
  const dir = path.join(sessionDir, 'subagents')
  let names
  try {
    names = await fsp.readdir(dir, { withFileTypes: true })
  } catch (err) {
    if (err && err.code === 'ENOENT') return []
    return []
  }
  const children = names.filter((entry) => entry.isDirectory() && isSessionId(entry.name))
  return Promise.all(children.map(async (entry) => {
    let running = false
    try {
      await fsp.access(path.join(dir, entry.name, 'output.json'))
    } catch (err) {
      running = err && err.code === 'ENOENT'
    }
    return { childId: entry.name, parentId, running }
  }))
}

function rememberLink(links, link) {
  const prev = links.get(link.childId)
  if (!prev || (link.running && !prev.running)) links.set(link.childId, link)
}

function attachSubagents(sessions, links, titles, now) {
  for (const row of sessions) {
    const link = links.get(row.id)
    if (!link) continue
    row.parentSessionId = link.parentId
    row.parentTitle = titles.get(link.parentId) || ''
    if (!link.running) continue
    const at = Date.parse(row.lastActionAt || row.updatedAt)
    if (Number.isFinite(at) && now - at <= SUBAGENT_RUNNING_MS) row.working = true
  }
}

export async function listSessions({
  sessionsRoot,
  cwd,
  limit = 80,
  isActive = () => false,
  isWorking = () => false,
} = {}) {
  const sessions = []
  const links = new Map()
  const titles = new Map()
  async function walk(dir, depth) {
    if (depth > 4) return
    let names
    try {
      names = await fsp.readdir(dir, { withFileTypes: true })
    } catch {
      return
    }
    for (const entry of names) {
      if (!entry.isDirectory()) continue
      const full = path.join(dir, entry.name)
      const summaryPath = path.join(full, 'summary.json')
      try {
        const summary = JSON.parse(await fsp.readFile(summaryPath, 'utf8'))
        const info = summary.info || {}
        const sessionCwd = info.cwd || ''
        const id = info.id || entry.name
        titles.set(id, summary.generated_title || summary.session_summary || entry.name)
        for (const link of await subagentLinks(full, id)) rememberLink(links, link)
        if (cwd && normalizePath(sessionCwd) !== normalizePath(cwd)) continue
        const journalAt = await journalStamp(full)
        sessions.push(rowFromSummary(summary, entry.name, isActive, isWorking, journalAt))
      } catch {
        await walk(full, depth + 1)
      }
    }
  }
  if (sessionsRoot) await walk(sessionsRoot, 0)
  attachSubagents(sessions, links, titles, Date.now())
  sessions.sort(compareSessionRows)
  return sessions.slice(0, Number(limit) || 80)
}

async function findSessionDir(sessionsRoot, sessionId) {
  if (!sessionsRoot || !isSessionId(sessionId)) return null
  async function walk(dir, depth) {
    if (depth > 4) return null
    let names
    try {
      names = await fsp.readdir(dir, { withFileTypes: true })
    } catch {
      return null
    }
    for (const entry of names) {
      if (!entry.isDirectory()) continue
      const full = path.join(dir, entry.name)
      if (entry.name === sessionId) {
        try {
          await fsp.access(path.join(full, 'summary.json'))
          return full
        } catch {
          /* keep looking */
        }
      }
      const nested = await walk(full, depth + 1)
      if (nested) return nested
    }
    return null
  }
  return walk(sessionsRoot, 0)
}

async function resolveSessionDir(sessionsRoot, sessionId) {
  const dir = await findSessionDir(sessionsRoot, sessionId)
  if (!dir) return null
  let realRoot
  let realDir
  try {
    realRoot = await fsp.realpath(sessionsRoot)
    realDir = await fsp.realpath(dir)
  } catch {
    return null
  }
  if (!insideRoot(realRoot, realDir)) return null
  return realDir
}

export async function renameSession({ sessionsRoot, sessionId, title } = {}) {
  const next = String(title ?? '').trim()
  if (!next) return { ok: false, error: 'title required' }
  const dir = await resolveSessionDir(sessionsRoot, sessionId)
  if (!dir) return { ok: false, error: 'not found' }
  const summaryPath = path.join(dir, 'summary.json')
  const summary = JSON.parse(await fsp.readFile(summaryPath, 'utf8'))
  summary.generated_title = next
  summary.title_is_manual = true
  await fsp.writeFile(summaryPath, `${JSON.stringify(summary)}\n`, 'utf8')
  return { ok: true, id: sessionId, title: next, titleIsManual: true }
}

export async function deleteSession({ sessionsRoot, sessionId, confirm } = {}) {
  if (confirm !== true) return { ok: true, removed: false, id: String(sessionId || '') }
  const dir = await resolveSessionDir(sessionsRoot, sessionId)
  if (!dir) return { ok: false, removed: false, error: 'not found' }
  await fsp.rm(dir, { recursive: true, force: false })
  return { ok: true, removed: true, id: sessionId }
}
