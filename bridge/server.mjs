#!/usr/bin/env node
/**
 * Grok Build phone bridge.
 *
 * Native Android APK talks REST + WebSocket here over Tailscale.
 * This process owns one `grok agent stdio` ACP child per phone session
 * and lists sessions from ~/.grok/sessions.
 */
import http from 'node:http'
import net from 'node:net'
import fs from 'node:fs'
import fsp from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { execFile, spawn } from 'node:child_process'
import { fileURLToPath } from 'node:url'
import { WebSocketServer } from 'ws'
import { coalesceHistory, eventInstant, historyWithClocks } from './history.mjs'
import { OTHER_WINDOW_TEXT, sessionIsActive, turnPayload } from './unfinished.mjs'
import { loadGrokContextSources, pickModelId, resolveContext } from './context.mjs'
import { createSessionLanes, queueLeft } from './lanes.mjs'
import { agentWorkPending, createAgentPool } from './pool.mjs'
import { listSessions as readSessionList } from './sessions.mjs'
import { configCall, modelStateOf, windowModelId } from './config.mjs'
import { forkCall, forkIsPrompt } from './fork.mjs'
import { rewindCall, rewindIsPrompt } from './rewind.mjs'
import { sessionUpdateParams } from './session-update.mjs'
import {
  ACP_REQUEST_TIMEOUT_MS,
  acpTimeoutError,
  appendJournal,
  promptRequestTimeoutMs,
  stopNotice,
  watchAgentExit,
  writeStderr,
} from './diag.mjs'
import { mdToHtml, wrapMdPage, wrapPlainPage } from './markdown.mjs'
import {
  MISSING_USAGE,
  acceptTurn,
  completeTurn,
  createTurnRecords,
  fillSessionUsage,
  renderClassified,
  sessionUsagePlan,
} from './footer.mjs'
import {
  PLAN_HINT,
  isExitPlanMethod,
  latestPlanEntries,
  planApprovalEvent,
  planApprovalResult,
  planModeView,
} from './plan.mjs'
import {
  AGENT_ARGS,
  ASK_WRITE_SHELL_DEFAULT,
  LEADER_AGENT_ARGS,
  permissionAcpResult,
  permissionReply,
} from './permission.mjs'
import { desktopWindowFlags, promptDrive, sessionIsResident } from './leader.mjs'
import {
  REARM_MS,
  bridgeHealthRestart,
  clearRestartRequest,
  rearmDecision,
  scheduleBridgeRestart,
} from './restart.mjs'
import { AcpAgent, promptBlocks } from './agent.mjs'
import { createDeviceQueue } from './device.mjs'
import { createHostClient } from './host-client.mjs'
import { HOST_PORT, listenNdjson } from './host.mjs'
import { eventFrame } from './host-protocol.mjs'
import { createHostFrameHandler, hostStatusFromPool, socketOpenMessages } from './host-snapshot.mjs'
import {
  cookieToken,
  contentTypeFor,
  isBlockedExt,
  isServableExt,
  pathFromViewUrl,
  resolveUnderRoot,
  skipDirName,
} from './files.mjs'
import { applyFolderActivity, createFolderActivityCache, warmFolderActivity } from './folder-activity.mjs'
import { createUsageWatch, writeAuthFile } from './usage.mjs'
import { handleHttp } from './routes.mjs'
import { tailscaleIp6 } from './phone-host.mjs'
import { loadLocalConfig } from './local-config.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const JOURNAL = path.join(__dirname, 'bridge.jsonl')
const RESTART_REQUEST = path.join(__dirname, 'restart.request.json')
const AGENT_ERR = path.join(__dirname, 'bridge.err.log')
const LOCAL_CONFIG = loadLocalConfig()
const HOME = LOCAL_CONFIG.home
const GROK_HOME = LOCAL_CONFIG.grokHome
const SESSIONS_DIR = path.join(GROK_HOME, 'sessions')
const PROJECTS_DIR = LOCAL_CONFIG.projectsDir
const folderActivity = createFolderActivityCache(path.join(GROK_HOME, 'phone-folder-activity.json'))
const GROK_BIN = LOCAL_CONFIG.grokBin
const PORT = LOCAL_CONFIG.port
const HOST = LOCAL_CONFIG.host
const BOOTED_AT = new Date().toISOString()
const UPDATE_DIR =
  process.env.GROK_PHONE_UPDATE_DIR || path.join(__dirname, '..', 'dist', 'phone-update')
const UPDATE_INSTALL_PS1 = process.env.GROK_PHONE_UPDATE_INSTALL_PS1 || ''
const TOKEN = (process.env.GROK_PHONE_TOKEN || readToken()).trim()

function readToken() {
  try {
    return fs.readFileSync(path.join(__dirname, 'token.txt'), 'utf8')
  } catch {
    return ''
  }
}

if (!TOKEN) {
  console.error('Missing token: set GROK_PHONE_TOKEN or write bridge/token.txt')
  process.exit(1)
}

function equalToken(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || a.length !== b.length) return false
  let out = 0
  for (let i = 0; i < a.length; i += 1) out |= a.charCodeAt(i) ^ b.charCodeAt(i)
  return out === 0
}

function tokenFromReq(req, url) {
  const header = req.headers.authorization || ''
  const bearer = header.startsWith('Bearer ') ? header.slice(7).trim() : ''
  const q = url.searchParams.get('token') || ''
  return bearer || q || req.headers['x-grok-token'] || cookieToken(req.headers.cookie) || ''
}

function requireAuth(req, url) {
  return equalToken(tokenFromReq(req, url), TOKEN)
}

let contextSourceCache = { stamp: '', sources: null }
const sessionWindows = new Map()

function contextSources() {
  const configPath = path.join(GROK_HOME, 'config.toml')
  const modelsPath = path.join(GROK_HOME, 'models_cache.json')
  const stamp = `${fileStamp(configPath)}|${fileStamp(modelsPath)}`
  if (contextSourceCache.stamp === stamp && contextSourceCache.sources) return contextSourceCache.sources
  const sources = loadGrokContextSources(GROK_HOME)
  contextSourceCache = { stamp, sources }
  return sources
}

function fileStamp(file) {
  try {
    return String(fs.statSync(file).mtimeMs)
  } catch {
    return 'missing'
  }
}

function rememberSessionWindow(sessionId, ctx) {
  if (!sessionId || !ctx?.window) return
  sessionWindows.set(sessionId, { window: ctx.window, compactAt: ctx.compactAt })
}

async function readJsonIfExists(file) {
  try {
    return JSON.parse(await fsp.readFile(file, 'utf8'))
  } catch {
    return null
  }
}

async function readSessionContext(sessionId, cwd) {
  const sources = contextSources()
  let summaryModel = ''
  let sessionWindow = 0
  let signals = null
  if (sessionId) {
    const dir = await findSessionDir(sessionId, cwd)
    if (dir) {
      const summary = await readJsonIfExists(path.join(dir, 'summary.json'))
      summaryModel = summary?.current_model_id || ''
      sessionWindow = summary?.context_window || 0
      signals = await readJsonIfExists(path.join(dir, 'signals.json'))
    }
  }
  const modelId = pickModelId({
    summaryModel,
    signalsModel: signals?.primaryModelId || '',
    defaultModel: sources.config.defaultModel,
  })
  const ctx = resolveContext({
    modelId,
    used: signals?.contextTokensUsed || 0,
    compactionCount: signals?.compactionCount || 0,
    signalsWindow: signals?.contextWindowTokens || 0,
    sessionWindow,
    sources,
  })
  rememberSessionWindow(sessionId, ctx)
  return {
    used: ctx.used,
    window: ctx.window,
    percent: ctx.percent,
    compactAt: ctx.compactAt,
    compactionCount: ctx.compactionCount,
  }
}

function contextFromMeta(obj) {
  if (!obj || typeof obj !== 'object') return 0
  const meta = obj._meta || {}
  return Number(meta.totalTokens || meta.inputTokens || meta.contextTokensUsed || 0) || 0
}

let lastContextKey = ''
function maybeBroadcastContext(sessionId, used) {
  const sources = contextSources()
  const cached = sessionWindows.get(sessionId)
  const fallback = resolveContext({
    modelId: sources.config.defaultModel,
    used: 0,
    sources,
  })
  const win = cached?.window || fallback.window
  const compactAt = cached?.compactAt || fallback.compactAt
  if (!sessionId || !used || !win) return
  const percent = Math.round((used / win) * 100)
  const key = `${sessionId}:${used}:${percent}:${win}`
  if (key === lastContextKey) return
  lastContextKey = key
  broadcast({
    type: 'context',
    sessionId,
    used,
    window: win,
    percent,
    compactAt,
  })
}

const SLASH_COMMANDS = [
  { name: '/stop', hint: 'Stop running turn (like Esc)' },
  { name: '/new', hint: 'New session in the same folder' },
  { name: '/compact', hint: 'Compact history' },
  { name: '/session-info', hint: 'Session status' },
  PLAN_HINT,
  { name: '/always-approve', hint: 'Auto-approve tool calls' },
  { name: '/model grok-4.6', hint: 'Switch model' },
  { name: '/effort high', hint: 'Reasoning effort' },
  { name: '/rename', hint: 'Rename session' },
  { name: '/rewind', hint: 'Rewind last turn' },
  { name: '/flush', hint: 'Save memory' },
]

function json(res, status, body) {
  const data = JSON.stringify(body)
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'Access-Control-Allow-Origin': '*',
    'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Grok-Token',
  })
  res.end(data)
}

async function readBody(req) {
  const chunks = []
  for await (const c of req) chunks.push(c)
  if (!chunks.length) return {}
  return JSON.parse(Buffer.concat(chunks).toString('utf8') || '{}')
}

async function listProjects() {
  const out = []
  let entries = []
  try {
    entries = await fsp.readdir(PROJECTS_DIR, { withFileTypes: true })
  } catch {
    return out
  }
  for (const e of entries) {
    if (!e.isDirectory()) continue
    if (e.name.startsWith('.')) continue
    out.push({
      name: e.name,
      path: path.join(PROJECTS_DIR, e.name),
    })
  }
  out.sort((a, b) => a.name.localeCompare(b.name))
  return out
}

async function listDir(dirPath, { order = '' } = {}) {
  const requested = path.resolve(dirPath || PROJECTS_DIR)
  const resolved = resolveUnderRoot(PROJECTS_DIR, requested) || PROJECTS_DIR
  const parent = path.dirname(resolved)
  const parentSafe = resolveUnderRoot(PROJECTS_DIR, parent) ? parent : PROJECTS_DIR
  const entries = []
  let items = []
  try {
    items = await fsp.readdir(resolved, { withFileTypes: true })
  } catch (err) {
    return { path: resolved, parent: parentSafe, error: String(err.message || err), entries: [] }
  }
  for (const e of items) {
    if (skipDirName(e.name) && e.isDirectory()) continue
    if (e.name.startsWith('.') && !e.isDirectory()) continue
    const full = path.join(resolved, e.name)
    if (e.isDirectory() || e.isFile()) {
      let mtimeMs = 0
      let size = null
      try {
        const st = await fsp.stat(full)
        mtimeMs = Math.trunc(st.mtimeMs)
        if (e.isFile()) size = st.size
      } catch {
        mtimeMs = 0
      }
      const row = { name: e.name, path: full, dir: e.isDirectory(), mtimeMs }
      if (size != null) row.size = size
      entries.push(row)
    }
  }
  if (order === 'activity') {
    return {
      path: resolved,
      parent: parentSafe,
      entries: await applyFolderActivity(entries, SESSIONS_DIR, folderActivity),
    }
  }
  entries.sort((a, b) => {
    if (a.dir !== b.dir) return a.dir ? -1 : 1
    return a.name.localeCompare(b.name)
  })
  return { path: resolved, parent: parentSafe, entries }
}

async function serveView(req, res, url) {
  const rel = pathFromViewUrl(url.pathname)
  if (!rel) {
    json(res, 400, { error: 'bad path' })
    return
  }
  const target = resolveUnderRoot(PROJECTS_DIR, rel)
  if (!target) {
    json(res, 403, { error: 'path outside projects' })
    return
  }
  if (isBlockedExt(target)) {
    json(res, 415, { error: 'media not served' })
    return
  }
  let st
  try {
    st = await fsp.stat(target)
  } catch {
    json(res, 404, { error: 'not found' })
    return
  }
  if (st.isDirectory()) {
    json(res, 400, { error: 'not a file' })
    return
  }
  if (!isServableExt(target)) {
    json(res, 415, { error: 'type not previewable' })
    return
  }
  if (st.size > 25 * 1024 * 1024) {
    json(res, 413, { error: 'file too large' })
    return
  }
  const headers = {
    'Cache-Control': 'private, max-age=60',
    'Set-Cookie': `grok_token=${encodeURIComponent(TOKEN)}; Path=/; SameSite=Lax`,
  }
  const ext = path.extname(target).toLowerCase()
  if ((ext === '.md' || ext === '.txt') && url.searchParams.get('raw') !== '1') {
    const raw = await fsp.readFile(target, 'utf8')
    const html = ext === '.md'
      ? wrapMdPage(mdToHtml(raw), path.basename(target))
      : wrapPlainPage(raw, path.basename(target))
    res.writeHead(200, { ...headers, 'Content-Type': 'text/html; charset=utf-8' })
    res.end(html)
    return
  }
  const body = await fsp.readFile(target)
  res.writeHead(200, { ...headers, 'Content-Type': contentTypeFor(target) })
  res.end(body)
}

function readActiveRows() {
  try {
    return JSON.parse(fs.readFileSync(path.join(GROK_HOME, 'active_sessions.json'), 'utf8'))
  } catch {
    return []
  }
}

async function listSessions({ cwd, limit = 80 } = {}) {
  const activeRows = readActiveRows()
  let busyIds = new Set()
  if (role === 'bridge') {
    try {
      const snap = await client().request('status')
      busyIds = new Set(snap?.busySessionIds || [])
    } catch {
      busyIds = new Set()
    }
  }
  return readSessionList({
    sessionsRoot: SESSIONS_DIR,
    cwd,
    limit,
    isActive: (id) => sessionIsActive(activeRows, id),
    isWorking: (id) => {
      if (role === 'bridge') return busyIds.has(id)
      const agent = pool?.get(id)
      return agent ? sessionBusy(id, agent) : false
    },
  })
}

function normalizePath(p) {
  return String(p || '').replace(/\//g, '\\').replace(/\\+$/, '').toLowerCase()
}

async function readHistoryTail(sessionId, cwd) {
  const dir = await findSessionDir(sessionId, cwd)
  if (!dir) return []
  const file = path.join(dir, 'updates.jsonl')
  let text = ''
  try {
    text = await fsp.readFile(file, 'utf8')
  } catch {
    return []
  }
  const lines = text.split('\n')
  return lines.length > 4000 ? lines.slice(-4000) : lines
}

async function readUpdatedAt(sessionId, cwd) {
  const dir = await findSessionDir(sessionId, cwd)
  if (!dir) return ''
  try {
    const summary = JSON.parse(await fsp.readFile(path.join(dir, 'summary.json'), 'utf8'))
    return summary.updated_at || summary.last_active_at || ''
  } catch {
    return ''
  }
}

async function sessionTotalText(sessionId) {
  const active = sessionIsActive(readActiveRows(), sessionId)
  if (!sessionUsagePlan({ active, sessionId })) return MISSING_USAGE
  try {
    const filled = await fillSessionUsage({ bin: GROK_BIN, active, sessionId })
    return renderClassified(filled)
  } catch {
    return MISSING_USAGE
  }
}

let leaderListAgent = null
let leaderEnsure = null
let leaderRowsInflight = null
const ENSURE_LEADER = path.join(__dirname, '..', 'scripts', 'ensure-grok-leader.ps1')

function ensureSharedLeader() {
  if (!leaderEnsure) {
    leaderEnsure = new Promise((resolve) => {
      execFile('pwsh', ['-NoProfile', '-File', ENSURE_LEADER], { windowsHide: true }, () => resolve())
    })
  }
  return leaderEnsure
}

function dropLeaderListAgent() {
  try {
    leaderListAgent?.proc?.kill()
  } catch {
    /* already gone */
  }
  leaderListAgent = null
}

async function leaderSessionRows() {
  if (leaderRowsInflight) return leaderRowsInflight
  leaderRowsInflight = loadLeaderRows().finally(() => {
    leaderRowsInflight = null
  })
  return leaderRowsInflight
}

async function loadLeaderRows() {
  await ensureSharedLeader()
  if (!leaderListAgent?.ready) {
    dropLeaderListAgent()
    leaderListAgent = new AcpAgent(LEADER_AGENT_ARGS)
    try {
      await leaderListAgent.ensure()
    } catch (err) {
      dropLeaderListAgent()
      leaderEnsure = null
      throw err
    }
  }
  try {
    return await leaderListAgent.request('_x.ai/sessions/list', {})
  } catch (err) {
    dropLeaderListAgent()
    leaderEnsure = null
    throw err
  }
}

async function desktopWindow(sessionId) {
  if (role === 'bridge') {
    return client().request('desktop', { sessionId })
  }
  const active = sessionIsActive(readActiveRows(), sessionId)
  if (!active) return desktopWindowFlags(false, false)
  let resident = false
  try {
    resident = sessionIsResident(await leaderSessionRows(), sessionId)
  } catch (err) {
    console.error('leader list', sessionId, err)
  }
  return desktopWindowFlags(active, resident)
}

async function desktopDrive(sessionId) {
  const bound = pool.get(sessionId)
  const active = sessionIsActive(readActiveRows(), sessionId)
  if (!active && !bound?.leader) return 'phone'
  let resident = false
  if (active && !bound?.leader) {
    try {
      resident = sessionIsResident(await leaderSessionRows(), sessionId)
    } catch (err) {
      console.error('leader list', sessionId, err)
    }
  }
  return promptDrive({ active, resident, leaderBound: bound?.leader === true })
}

async function loadHistory(sessionId, cwd) {
  const lines = await readHistoryTail(sessionId, cwd)
  const window = await desktopWindow(sessionId)
  return {
    items: historyWithClocks(lines, turnRecords.historyClocks(sessionId), { maxItems: 200, maxText: 16000 }),
    updatedAt: await readUpdatedAt(sessionId, cwd),
    otherWindow: window.otherWindow,
    leaderShared: window.leaderShared,
    turnUpdates: turnPayload(lines),
    sessionTotal: await sessionTotalText(sessionId),
    plan: latestPlanEntries(lines),
    planMode: await readPlanMode(sessionId, cwd),
  }
}

async function readPlanMode(sessionId, cwd) {
  const dir = await findSessionDir(sessionId, cwd)
  if (!dir) return null
  try {
    const raw = JSON.parse(await fsp.readFile(path.join(dir, 'plan_mode.json'), 'utf8'))
    return planModeView(raw)
  } catch {
    return null
  }
}

async function endTurnWire(sessionId, killed) {
  return completeTurn(turnRecords, {
    sessionId,
    killed,
    endedAt: Date.now(),
    active: sessionIsActive(readActiveRows(), sessionId),
    bin: GROK_BIN,
  })
}

async function findSessionDir(sessionId, cwd) {
  if (cwd) {
    const encoded = encodeURIComponent(cwd).replace(/'/g, '%27')
    const direct = path.join(SESSIONS_DIR, encoded, sessionId)
    try {
      await fsp.access(path.join(direct, 'summary.json'))
      return direct
    } catch {
      /* fall through */
    }
  }
  async function walk(dir, depth) {
    if (depth > 4) return null
    let names
    try {
      names = await fsp.readdir(dir, { withFileTypes: true })
    } catch {
      return null
    }
    for (const e of names) {
      if (!e.isDirectory()) continue
      const full = path.join(dir, e.name)
      if (e.name === sessionId) {
        try {
          await fsp.access(path.join(full, 'summary.json'))
          return full
        } catch {
          /* continue */
        }
      }
      const nested = await walk(full, depth + 1)
      if (nested) return nested
    }
    return null
  }
  return walk(SESSIONS_DIR, 0)
}

const role = process.env.GROK_PHONE_ROLE === 'host' ? 'host' : 'bridge'
let hostLink = null
const lanes = createSessionLanes()
const suppressCounts = new Map()
const IDLE_AGENT_MS = 15 * 60 * 1000
const sockets = new Set()
let forkUnavailable = false
let rewindUnavailable = false
const turnRecords = createTurnRecords()

function broadcast(obj) {
  if (role === 'host') {
    hostLink?.emit(eventFrame(obj))
    return
  }
  const data = JSON.stringify(obj)
  for (const ws of sockets) {
    if (ws.readyState === 1) ws.send(data)
  }
}

function endTurn(sessionId, fields) {
  const left = queueLeft(lanes.lane(sessionId).waitQueue.list())
  broadcast({ type: 'turn_end', sessionId, ...fields, queueLeft: left })
}

function sendSocket(ws, obj) {
  if (!ws || ws.readyState !== 1) return
  try {
    ws.send(JSON.stringify(obj))
  } catch (err) {
    console.error('ws send', err)
  }
}

function openPhoneSocket() {
  let found = null
  for (const ws of sockets) {
    if (ws.readyState === 1) found = ws
  }
  return found
}

const deviceQueue = createDeviceQueue({
  send(payload) {
    const ws = openPhoneSocket()
    if (!ws) return false
    sendSocket(ws, payload)
    return true
  },
})

function suppressSession(sessionId) {
  const id = String(sessionId || '')
  suppressCounts.set(id, (suppressCounts.get(id) || 0) + 1)
}

function unsuppressSession(sessionId) {
  const id = String(sessionId || '')
  const next = (suppressCounts.get(id) || 1) - 1
  if (next <= 0) suppressCounts.delete(id)
  else suppressCounts.set(id, next)
}

function onAgentUpdate(ag, msg) {
  pool.touch(ag)
  if (msg.type === 'agent_exit') {
    console.error('phone agent exit', ag.boundSession || 'standby', msg.code ?? '', msg.signal ?? '')
    if (ag.boundSession) broadcast({ type: 'plan_approval_clear', sessionId: ag.boundSession })
    return
  }
  if (msg.type === 'update') {
    const update = msg.params?.update || {}
    const sessionId = msg.params?.sessionId
    if (sessionId && suppressCounts.get(sessionId) > 0) return
    broadcast({
      type: 'update',
      sessionId,
      update,
      at: eventInstant(msg),
    })
    const used = contextFromMeta(update) || contextFromMeta(msg.params)
    if (used) maybeBroadcastContext(sessionId, used)
    if (sessionId) turnRecords.noteTurnUsage(sessionId, update)
    const cwd = ag.loaded?.sessionId === sessionId ? ag.loaded.cwd : undefined
    if (update.sessionUpdate === 'plan' && sessionId) {
      readPlanMode(sessionId, cwd)
        .then((planMode) => broadcast({ type: 'plan_mode', sessionId, planMode }))
        .catch((err) => console.error('plan mode', err))
    }
    return
  }
  broadcast(msg)
}

function createTrackedAgent(options = {}) {
  const ag = new AcpAgent(options.leader ? LEADER_AGENT_ARGS : AGENT_ARGS)
  ag.onUpdate((msg) => onAgentUpdate(ag, msg))
  ag.ensure().catch((err) => console.error('ACP start failed', err))
  return ag
}

const pool = role === 'host' ? createAgentPool({ createAgent: createTrackedAgent }) : null
if (pool) pool.ensureStandby()

function startHostTask() {
  return new Promise((resolve) => {
    execFile(
      'pwsh',
      ['-NoProfile', '-Command', "Start-ScheduledTask -TaskName 'GrokBuildPhoneHost'"],
      { windowsHide: true },
      () => resolve(),
    )
  })
}

let hostClient = null
function client() {
  if (!hostClient) {
    hostClient = createHostClient({
      port: HOST_PORT,
      startTask: startHostTask,
      onEvent(msg) { broadcast(msg) },
    })
  }
  return hostClient
}

function sessionBusy(id, ag) {
  const row = lanes.lane(id)
  return agentWorkPending(ag, {
    turnDepth: row.turnDepth,
    waiting: row.waitQueue.list().length,
  })
}

async function restartStatus() {
  let requestText = null
  try {
    requestText = fs.readFileSync(RESTART_REQUEST, 'utf8')
  } catch {
    requestText = null
  }
  let busyCount = 0
  if (role === 'host' && pool) busyCount = pool.busyCount(sessionBusy)
  if (role === 'bridge') {
    try {
      const snap = await client().request('status')
      busyCount = Number(snap?.busyCount) || 0
    } catch {
      busyCount = 0
    }
  }
  return bridgeHealthRestart({ requestText, busyCount })
}

async function rearmRestartIfNeeded() {
  let requestText = null
  try {
    requestText = await fsp.readFile(RESTART_REQUEST, 'utf8')
  } catch {
    return
  }
  const decision = rearmDecision({ requestText, taskAlreadyRunning: false })
  if (!decision.start) return
  const result = await scheduleBridgeRestart(path.join(__dirname, '..'), undefined, {
    force: decision.force,
  })
  if (result.scheduled && !result.already) console.log('restart rearmed')
}

const idleReap = role === 'host' ? setInterval(() => {
  try {
    const dropped = pool.reapIdle({ idleMs: IDLE_AGENT_MS, busy: sessionBusy })
    if (dropped) console.log('idle agent reaped', dropped)
  } catch (err) {
    console.error('idle reap', err)
  }
}, 60_000) : null
if (idleReap && typeof idleReap.unref === 'function') idleReap.unref()

let restartRearm = null

const server = http.createServer((req, res) => {
  handleHttp(req, res, {
    json,
    requireAuth,
    serveView,
    pool,
    broadcast,
    appendJournal,
    JOURNAL,
    listProjects,
    listDir,
    listSessions,
    readBody,
    restartStatus,
    loadHistory,
    queueSnapshot,
    openNewSession,
    readActiveRows,
    SLASH_COMMANDS,
    GROK_BIN,
    GROK_HOME,
    HOST,
    PORT,
    BOOTED_AT,
    UPDATE_DIR,
    UPDATE_INSTALL_PS1,
    PROJECTS_DIR,
    SESSIONS_DIR,
    deviceRequest: (body) => deviceQueue.request(body),
    deviceQueue,
  })
})

const wss = new WebSocketServer({ server, path: '/ws' })
wss.on('connection', async (ws, req) => {
  const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`)
  if (!requireAuth(req, url)) {
    ws.close(4401, 'unauthorized')
    return
  }
  sockets.add(ws)
  console.log(`WS connected ${req.socket?.remoteAddress || '?'}`)
  const helloSources = contextSources()
  const helloCtx = resolveContext({
    modelId: helloSources.config.defaultModel,
    used: 0,
    sources: helloSources,
  })
  const helloHost = role === 'bridge' ? await client().request('status').catch(() => null) : null
  ws.send(
    JSON.stringify({
      type: 'hello',
      agentReady: role === 'host' ? pool.readyAgent()?.ready === true : helloHost?.busyCount >= 0,
      commands: SLASH_COMMANDS,
      compactAt: helloCtx.compactAt,
      contextWindow: helloCtx.window,
      ...(role === 'host' && modelStateOf(pool.readyAgent()?.capabilities)
        ? { modelState: modelStateOf(pool.readyAgent().capabilities) }
        : helloHost?.modelState
          ? { modelState: helloHost.modelState }
          : {}),
      forkAvailable: forkUnavailable !== true,
      rewindAvailable: rewindUnavailable !== true,
      ...(usageWatch.percent() === null ? {} : { usagePercent: usageWatch.percent() }),
    }),
  )
  const opened = role === 'host'
    ? hostStatusFromPool(pool, lanes, sessionBusy)
    : helloHost
  for (const event of socketOpenMessages(opened)) sendSocket(ws, event)

  ws.on('message', async (raw) => {
    let msg
    try {
      msg = JSON.parse(String(raw))
    } catch {
      sendSocket(ws, { type: 'error', message: 'invalid json' })
      return
    }
    try {
      if (role === 'bridge' && deviceQueue.acceptsPhone(msg)) {
        deviceQueue.onPhone(msg)
        return
      }
      await handleWs(ws, msg)
    } catch (err) {
      sendSocket(ws, {
        type: 'error',
        requestId: msg.requestId,
        sessionId: msg.sessionId,
        message: String(err.message || err),
      })
    }
  })
  ws.on('close', () => sockets.delete(ws))
})

function publishQueue(sessionId) {
  const id = String(sessionId || '')
  const row = lanes.lane(id)
  row.queueRev += 1
  broadcast({
    type: 'prompt_queued',
    sessionId: id,
    queueRev: row.queueRev,
    items: row.waitQueue.list(),
  })
}

async function queueSnapshot(sessionId) {
  if (role === 'bridge') {
    try {
      const snap = await client().request('status')
      return { items: snap?.queues?.[sessionId] || [], rev: 0 }
    } catch {
      return { items: [], rev: 0 }
    }
  }
  return lanes.snapshot(sessionId)
}

function queueFields(sessionId) {
  const snap = queueSnapshot(sessionId)
  return { waiting: snap.items, queueRev: snap.rev }
}

async function openNewSession(cwd) {
  const opened = await pool.bindNewSession(cwd, (ag, dir) => ag.newSession(dir))
  return opened.result
}

async function sessionAgent(sessionId, cwd) {
  const drive = await desktopDrive(sessionId)
  if (drive === 'refuse') throw new Error(OTHER_WINDOW_TEXT)
  const ag = await pool.agentFor(sessionId, { leader: drive === 'leader' })
  pool.touch(ag)
  if (!ag.loaded || ag.loaded.sessionId !== sessionId || ag.loaded.bootId !== ag.bootId) {
    if (!cwd) throw new Error('cwd required')
    await ag.loadSession(sessionId, cwd)
  }
  return ag
}

async function runPromptTurn({ ws, requestId, sessionId, cwd, text, blocks, immediate }) {
  const reply = (obj) => sendSocket(ws, { requestId, sessionId, ...obj })
  const row = lanes.lane(sessionId)
  const drive = await desktopDrive(sessionId)
  if (drive === 'refuse') throw new Error(OTHER_WINDOW_TEXT)
  const ag = await pool.agentFor(sessionId, { leader: drive === 'leader' })
  pool.touch(ag)
  let settled
  try {
    settled = await row.turnLane.submit({
      immediate: immediate === true,
      cancel: () => ag.cancel(sessionId),
      run: async () => {
        const priorItems = coalesceHistory(
          await readHistoryTail(sessionId, cwd),
          { pin: false, maxText: 16000 },
        )
        acceptTurn(turnRecords, sessionId, priorItems)
        broadcast({ type: 'turn_start', sessionId, requestId })
        return ag.prompt(sessionId, text, cwd, blocks)
      },
    })
  } catch (err) {
    if (ag.takeStop()) {
      const killed = ag.lastStop === 'killed'
      const extra = await endTurnWire(sessionId, killed)
      endTurn(sessionId, { stopped: true, requestId, ...extra })
      return null
    }
    throw err
  }
  ag.takeStop()
  if (!settled || settled.outcome === 'skipped') return settled
  if (settled.outcome === 'replaced') {
    broadcast({ type: 'turn_replaced', sessionId, requestId })
    return settled
  }
  const result = settled.result
  const used = contextFromMeta(result) || contextFromMeta(result?._meta)
  if (used) maybeBroadcastContext(sessionId, used)
  reply({ type: 'context', sessionId, ...(await readSessionContext(sessionId, cwd)), ...queueFields(sessionId) })
  const extra = await endTurnWire(sessionId, false)
  endTurn(sessionId, { result, requestId, ...extra })
  return settled
}

async function drainWaiting(ws, epoch, sessionId) {
  const row = lanes.lane(sessionId)
  while (row.queueEpoch === epoch) {
    const next = row.waitQueue.shift()
    publishQueue(next?.sessionId || sessionId)
    if (!next || row.queueEpoch !== epoch) return
    const blocks = Array.isArray(next.blocks) && next.blocks.length
      ? next.blocks
      : [{ type: 'text', text: next.text }]
    const settled = await runPromptTurn({
      ws,
      requestId: next.requestId,
      sessionId: next.sessionId,
      cwd: next.cwd,
      text: next.text,
      blocks,
      immediate: false,
    })
    if (!settled || settled.outcome !== 'end' || row.queueEpoch !== epoch) return
  }
}

async function runAndDrain({ ws, requestId, sessionId, cwd, text, blocks, immediate }) {
  const row = lanes.lane(sessionId)
  const epoch = row.queueEpoch
  row.turnDepth += 1
  try {
    const settled = await runPromptTurn({
      ws,
      requestId,
      sessionId,
      cwd,
      text,
      blocks,
      immediate,
    })
    if (settled?.outcome === 'end' && row.queueEpoch === epoch) {
      await drainWaiting(ws, epoch, sessionId)
    }
    return settled
  } finally {
    row.turnDepth -= 1
  }
}

async function handleWs(ws, msg) {
  if (role === 'bridge' && msg.type !== 'ping' && msg.type !== 'log') {
    const result = await client().request('phone', { msg })
    for (const item of result?.replies || []) sendSocket(ws, item)
    return
  }
  const reply = (obj) =>
    sendSocket(ws, { requestId: msg.requestId, sessionId: msg.sessionId, ...obj })

  if (msg.type === 'ping') {
    reply({ type: 'pong' })
    return
  }
  if (msg.type === 'context') {
    const sessionId = msg.sessionId
    if (!sessionId) throw new Error('sessionId required')
    reply({ type: 'context', sessionId, ...(await readSessionContext(sessionId, msg.cwd)), ...queueFields(sessionId) })
    return
  }
  if (msg.type === 'create') {
    const cwd = msg.cwd
    if (!cwd) throw new Error('cwd required')
    const result = await openNewSession(cwd)
    reply({ type: 'ready', sessionId: result.sessionId, cwd, mode: 'new' })
    reply({ type: 'context', sessionId: result.sessionId, ...(await readSessionContext(result.sessionId, cwd)), ...queueFields(result.sessionId) })
    return
  }
  if (msg.type === 'resume' || msg.type === 'load') {
    const cwd = msg.cwd
    const sessionId = msg.sessionId
    if (!sessionId) throw new Error('sessionId required')
    const history = await loadHistory(sessionId, cwd)
    reply({ type: 'history', sessionId, cwd, ...history })
    if (history.otherWindow) {
      reply({ type: 'ready', sessionId, cwd, mode: 'resume', otherWindow: true })
      return
    }
    if (!history.leaderShared) await sessionAgent(sessionId, cwd)
    reply({ type: 'ready', sessionId, cwd, mode: 'resume' })
    reply({ type: 'context', sessionId, ...(await readSessionContext(sessionId, cwd)), ...queueFields(sessionId) })
    return
  }
  if (msg.type === 'prompt') {
    const { sessionId } = msg
    const blocks = promptBlocks(msg)
    if (!sessionId) throw new Error('sessionId required')
    if (await desktopDrive(sessionId) === 'refuse') throw new Error(OTHER_WINDOW_TEXT)
    if (!blocks.length) throw new Error('empty prompt')
    const trimmed = String(msg.text || blocks[blocks.length - 1].text)
    if (/^\/new\b/i.test(trimmed)) {
      const cwd = msg.cwd
      if (!cwd) throw new Error('cwd required for /new')
      const result = await openNewSession(cwd)
      reply({ type: 'ready', sessionId: result.sessionId, cwd, mode: 'new' })
      return
    }
    const row = lanes.lane(sessionId)
    const decision = lanes.classify(sessionId, {
      immediate: msg.immediate === true,
      text: trimmed,
    })
    if (!decision.text) throw new Error('empty prompt')
    if (decision.store) {
      const listed = row.waitQueue.append(decision.text, {
        sessionId,
        cwd: msg.cwd,
        requestId: msg.requestId,
        blocks,
      })
      if (!listed) throw new Error('empty prompt')
      publishQueue(sessionId)
      return
    }
    await runAndDrain({
      ws,
      requestId: msg.requestId,
      sessionId,
      cwd: msg.cwd,
      text: decision.text,
      blocks,
      immediate: decision.cancel,
    })
    return
  }
  if (msg.type === 'cancel') {
    const sessionId = String(msg.sessionId || '')
    reply({ type: 'stopping', sessionId })
    if (!sessionId) {
      reply({ type: 'cancelled', sessionId, stop: 'idle', notice: '' })
      return
    }
    const row = lanes.lane(sessionId)
    row.queueEpoch += 1
    row.waitQueue.clear()
    publishQueue(sessionId)
    row.turnLane.dropWaiting()
    let running = pool.get(sessionId)
    if (!running && await desktopDrive(sessionId) === 'leader') {
      const cwd = String(msg.cwd || '')
      running = await pool.agentFor(sessionId, { leader: true })
      if (cwd && (!running.loaded || running.loaded.sessionId !== sessionId)) {
        await running.loadSession(sessionId, cwd)
      }
    }
    const how = running ? await running.stopTurn(sessionId) : 'idle'
    const notice = stopNotice(how)
    if (how !== 'cancelled') {
      const extra = await endTurnWire(sessionId, how === 'killed')
      endTurn(sessionId, { stopped: true, stop: how, notice, ...extra })
    }
    reply({ type: 'cancelled', sessionId, stop: how, notice })
    return
  }
  if (msg.type === 'queue_now') {
    const taken = lanes.take(msg.sessionId, msg.id)
    if (!taken) throw new Error('queued message is no longer in the queue')
    publishQueue(taken.sessionId)
    const blocks = Array.isArray(taken.item.blocks) && taken.item.blocks.length
      ? taken.item.blocks
      : [{ type: 'text', text: taken.item.text }]
    await runAndDrain({
      ws,
      requestId: msg.requestId,
      sessionId: taken.sessionId,
      cwd: taken.item.cwd || msg.cwd,
      text: taken.item.text,
      blocks,
      immediate: true,
    })
    return
  }
  if (msg.type === 'queue_edit') {
    const edited = lanes.edit(msg.sessionId, msg.id, msg.text)
    if (!edited) throw new Error('queued message is no longer in the queue')
    publishQueue(edited.sessionId)
    return
  }
  if (msg.type === 'queue_discard') {
    const dropped = lanes.discard(msg.sessionId, msg.id)
    if (!dropped) throw new Error('queued message is no longer in the queue')
    publishQueue(dropped.sessionId)
    return
  }
  if (msg.type === 'fork') {
    const sessionId = String(msg.sessionId || '')
    const cwd = String(msg.cwd || '')
    suppressSession(sessionId)
    try {
      const call = forkCall({ sessionId, choice: msg.choice })
      if (call.method !== 'x.ai/session/fork' || forkIsPrompt(call)) {
        throw new Error('fork is not a prompt')
      }
      const ag = await sessionAgent(sessionId, cwd)
      const result = await ag.request(call.method, call.params)
      if (!ag.turn) ag.loaded = null
      const created = result && typeof result.sessionId === 'string' ? result.sessionId : ''
      reply({ type: 'fork_created', sessionId, created, choice: call.choice })
    } catch (err) {
      const code = err && err.acp && typeof err.acp.code === 'number' ? err.acp.code : null
      if (code === -32601) {
        forkUnavailable = true
        reply({ type: 'fork_unavailable', sessionId, code: -32601 })
      } else {
        reply({
          type: 'fork_error',
          sessionId,
          message: String(err && err.message ? err.message : err),
          code,
        })
      }
    } finally {
      unsuppressSession(sessionId)
    }
    return
  }
  if (msg.type === 'rewind') {
    const sessionId = String(msg.sessionId || '')
    const cwd = String(msg.cwd || '')
    suppressSession(sessionId)
    try {
      const call = rewindCall({ sessionId })
      if (!call.method.startsWith('rewind/') || rewindIsPrompt(call)) {
        throw new Error('rewind is not a prompt')
      }
      if (JSON.stringify(call).includes('--restore-code')) throw new Error('restore-code is off')
      const ag = await sessionAgent(sessionId, cwd)
      await ag.request(call.method, call.params)
      reply({ type: 'rewind_done', sessionId })
    } catch (err) {
      const code = err && err.acp && typeof err.acp.code === 'number' ? err.acp.code : null
      if (code === -32601) {
        rewindUnavailable = true
        reply({ type: 'rewind_unavailable', sessionId, code: -32601 })
      } else {
        reply({
          type: 'rewind_error',
          sessionId,
          message: String(err && err.message ? err.message : err),
          code,
        })
      }
    } finally {
      unsuppressSession(sessionId)
    }
    return
  }
  if (msg.type === 'set_config') {
    const sessionId = String(msg.sessionId || '')
    const cwd = String(msg.cwd || '')
    let call
    try {
      if (!sessionId) throw new Error('sessionId required')
      let modelId = msg.modelId
      if (String(msg.configId || '') === 'context_window') {
        const dir = await findSessionDir(sessionId, cwd)
        if (dir) {
          const summary = await readJsonIfExists(path.join(dir, 'summary.json'))
          modelId = windowModelId(msg.modelId, summary && summary.current_model_id)
        }
      }
      call = configCall({
        sessionId,
        configId: msg.configId,
        value: msg.value,
        modelId,
      })
    } catch (err) {
      reply({ type: 'config_error', sessionId, message: String(err.message || err) })
      return
    }
    const windowChange = call.configId === 'context_window'
    if (!windowChange) suppressSession(sessionId)
    try {
      const ag = await sessionAgent(sessionId, cwd)
      await ag.request(call.method, call.params)
      if (windowChange) await readSessionContext(sessionId, cwd)
      reply({
        type: 'config_applied',
        sessionId,
        configId: call.configId,
        value: call.value,
      })
    } catch (err) {
      reply({ type: 'config_error', sessionId, message: String(err.message || err) })
    } finally {
      if (!windowChange) unsuppressSession(sessionId)
    }
    return
  }
  if (msg.type === 'permission_mode') {
    pool.setAsk(msg.ask === true)
    reply({ type: 'permission_mode', ask: pool.ask() === true })
    return
  }
  if (msg.type === 'permission_choice') {
    const ok = pool.answerPermission(msg.acpId, msg.optionId)
    reply({ type: 'permission_choice', ok: ok === true })
    return
  }
  if (msg.type === 'plan_choice') {
    const ok = pool.answerPlan(msg.sessionId, msg.acpId, msg.outcome, msg.feedback)
    reply({ type: 'plan_choice', sessionId: msg.sessionId, ok: ok === true })
    return
  }
  if (msg.type === 'log') {
    const lines = Array.isArray(msg.lines) ? msg.lines : []
    for (const line of lines) {
      appendJournal(JOURNAL, { event: 'phone', line: String(line) })
    }
    return
  }
  throw new Error(`unknown type ${msg.type}`)
}

const authFile = path.join(GROK_HOME, 'auth.json')
const usageWatch = createUsageWatch({
  readFile: () => fsp.readFile(authFile, 'utf8'),
  writeFile: (text) => writeAuthFile(authFile, text),
  onPercent(percent) {
    broadcast({ type: 'usage', usagePercent: percent })
  },
  onError(err) {
    console.error(`usage ${err.message}`)
  },
})

const extraListeners = []
const TAILSCALE_EXE = process.env.GROK_TAILSCALE
  || (process.platform === 'win32' ? 'C:\\Program Files\\Tailscale\\tailscale.exe' : 'tailscale')

function listenPhoneIpv6() {
  execFile(TAILSCALE_EXE, ['ip', '-6'], { timeout: 5000, windowsHide: true }, (err, stdout) => {
    const ip6 = tailscaleIp6(err ? '' : stdout)
    if (!ip6) {
      console.error('tailscale ipv6 missing')
      return
    }
    const extra = net.createServer((socket) => {
      server.emit('connection', socket)
    })
    extra.on('error', (error) => {
      console.error(`ipv6 listen ${ip6}:${PORT} ${error.message}`)
    })
    extra.listen(PORT, ip6, () => {
      console.log(`Grok phone bridge http://[${ip6}]:${PORT}`)
    })
    extraListeners.push(extra)
  })
}

if (role === 'host') {
  hostLink = listenNdjson(HOST_PORT, createHostFrameHandler({
    pool,
    lanes,
    sessionBusy,
    desktopWindow,
    handleWs,
  }))
  console.log(`Grok phone host 127.0.0.1:${HOST_PORT}`)
} else {
  server.listen(PORT, HOST, () => {
    clearRestartRequest(RESTART_REQUEST)
    restartRearm = setInterval(() => {
      rearmRestartIfNeeded().catch((err) => console.error('restart rearm', err))
    }, REARM_MS)
    if (typeof restartRearm.unref === 'function') restartRearm.unref()
    console.log(`Grok phone bridge http://${HOST}:${PORT}`)
    console.log(`Health: http://127.0.0.1:${PORT}/health`)
    console.log(`WS:     ws://[tailscale-ipv6]:${PORT}/ws?token=…`)
    listenPhoneIpv6()
    usageWatch.start()
    warmFolderActivity(PROJECTS_DIR, SESSIONS_DIR, folderActivity)
  })
}

function shutdown() {
  if (idleReap) clearInterval(idleReap)
  if (restartRearm) clearInterval(restartRearm)
  usageWatch.stop()
  if (role === 'host') pool.killAll()
  else hostClient?.close()
  for (const extra of extraListeners) extra.close()
  server.close(() => process.exit(0))
  setTimeout(() => process.exit(0), 1500)
}
process.on('SIGINT', shutdown)
process.on('SIGTERM', shutdown)
