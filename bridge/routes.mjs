/**
 * HTTP routes for the phone bridge.
 * The agent process and the WebSocket stay in server.mjs.
 */
import fs from 'node:fs'
import fsp from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { OTHER_WINDOW_TEXT, sessionIsActive } from './unfinished.mjs'
import { deleteSession, renameSession } from './sessions.mjs'
import {
  RAW_MAX_BYTES,
  createFolder,
  rawDownloadPlan,
  saveUpload,
  uploadPlan,
} from './files.mjs'
import { installDroppedApk, publicUpdateView, readUpdateManifest, runProcess } from './update.mjs'
import { forceFromBody, scheduleBridgeRestart } from './restart.mjs'
import { deviceAction, prepareByteRead, prepareByteWrite } from './device.mjs'
import { listWithGrok, speechPlan, streamWithGrok } from './tts.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

let updateInstall = null
let bridgeRestart = null

async function readCapped(req, max, readRaw) {
  if (typeof readRaw === 'function') return readRaw(req, max)
  const chunks = []
  let total = 0
  for await (const chunk of req) {
    const buf = Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk)
    total += buf.length
    if (total > max) return { overflow: true, buffer: Buffer.alloc(0) }
    chunks.push(buf)
  }
  return { overflow: false, buffer: Buffer.concat(chunks) }
}

export async function handleHttp(req, res, deps) {
  const {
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
    deviceRequest = null,
    deviceQueue = null,
    deviceFiles = fs,
    readRaw = null,
  } = deps
  const url = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`)
  if (req.method === 'OPTIONS') {
    res.writeHead(204, {
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Grok-Token',
      'Access-Control-Allow-Methods': 'GET,POST,OPTIONS',
    })
    res.end()
    return
  }

  if (url.pathname === '/health') {
    const restart = typeof restartStatus === 'function'
      ? await restartStatus()
      : { pending: false, force: false, busyCount: 0, ready: false }
    json(res, 200, {
      ok: true,
      grokBin: GROK_BIN,
      grokHome: GROK_HOME,
      agentReady: pool?.readyAgent()?.ready === true,
      host: HOST,
      port: PORT,
      pid: process.pid,
      bootedAt: BOOTED_AT,
      restart,
    })
    return
  }

  if (!requireAuth(req, url)) {
    json(res, 401, { error: 'unauthorized' })
    return
  }

  try {
    if (url.pathname.startsWith('/view/') && req.method === 'GET') {
      await serveView(req, res, url)
      return
    }
    if (url.pathname === '/api/update/latest' && req.method === 'GET') {
      const manifest = await readUpdateManifest(UPDATE_DIR)
      json(res, 200, publicUpdateView(manifest))
      return
    }
    if (url.pathname === '/api/update/apk' && req.method === 'GET') {
      const manifest = await readUpdateManifest(UPDATE_DIR)
      if (!manifest.ok) {
        json(res, 404, { error: manifest.error || 'APK is missing from the drop folder' })
        return
      }
      res.writeHead(200, {
        'Content-Type': 'application/vnd.android.package-archive',
        'Content-Length': manifest.size,
        'Cache-Control': 'no-store',
      })
      const stream = fs.createReadStream(manifest.apkPath)
      stream.on('error', () => {
        if (!res.headersSent) json(res, 500, { error: 'read failed' })
        else res.destroy()
      })
      stream.pipe(res)
      return
    }
    if (url.pathname === '/api/update/install' && req.method === 'POST') {
      if (updateInstall) {
        json(res, 409, { ok: false, error: 'install is already running' })
        return
      }
      const job = installDroppedApk({
        dir: UPDATE_DIR,
        scriptPath: UPDATE_INSTALL_PS1,
        onProgress: (step) => broadcast({ type: 'update_progress', ...step }),
      })
      updateInstall = job
      try {
        const result = await job
        console.log(
          `update install ok=${result.ok} version=${result.versionName || ''} error=${result.error || ''}`,
        )
        json(res, result.ok ? 200 : 500, result)
      } finally {
        if (updateInstall === job) updateInstall = null
      }
      return
    }
    if (url.pathname === '/api/bridge/restart' && req.method === 'POST') {
      if (bridgeRestart) {
        json(res, 409, { ok: false, scheduled: false, error: 'restart is already being scheduled' })
        return
      }
      const body = await readBody(req)
      const job = scheduleBridgeRestart(path.join(__dirname, '..'), runProcess, {
        force: forceFromBody(body),
      })
      bridgeRestart = job
      try {
        const parsed = await job
        if (parsed.ok) {
          appendJournal(JOURNAL, {
            event: 'restart_scheduled',
            pid: process.pid,
            line: parsed.already ? 'already' : 'scheduled',
          })
        }
        console.log(`bridge restart scheduled=${parsed.ok} already=${parsed.already === true}`)
        json(res, parsed.ok ? 202 : 500, parsed)
      } finally {
        if (bridgeRestart === job) bridgeRestart = null
      }
      return
    }
    if (url.pathname === '/api/tts/voices' && req.method === 'GET') {
      const list = typeof deps.listVoices === 'function' ? deps.listVoices : () => listWithGrok(GROK_HOME)
      const result = await list()
      if (!result?.ok) {
        json(res, result?.status || 502, { error: result?.error || 'failed to load voices' })
        return
      }
      json(res, 200, { voices: result.voices || [] })
      return
    }
    if (url.pathname === '/api/tts' && req.method === 'POST') {
      const body = await readBody(req)
      const plan = speechPlan(body)
      if (!plan.ok) {
        json(res, plan.status, { error: plan.error })
        return
      }
      const stream = typeof deps.stream === 'function'
        ? deps.stream
        : (item, onAudio, shouldStop) => streamWithGrok(item, GROK_HOME, onAudio, undefined, undefined, shouldStop)
      let started = false
      let clientGone = false
      res.on('close', () => { clientGone = true })
      const result = await stream(plan, (buf) => {
        if (clientGone) return
        if (!started) {
          started = true
          res.writeHead(200, {
            'Content-Type': 'audio/pcm',
            'X-Audio-Sample-Rate': '24000',
            'Cache-Control': 'no-store',
            'Access-Control-Allow-Origin': '*',
          })
        }
        res.write(buf)
      }, () => clientGone)
      if (!started) {
        json(res, result?.status || 502, { error: result?.error || 'failed to synthesize speech' })
        return
      }
      res.end()
      return
    }
    if (url.pathname === '/api/device' && req.method === 'POST') {
      const body = await readBody(req)
      if (!deviceAction(body)) {
        json(res, 400, { error: 'unknown action' })
        return
      }
      if (typeof deviceRequest !== 'function') {
        json(res, 500, { error: 'device queue missing' })
        return
      }
      const result = await deviceRequest(body)
      json(res, 200, { text: String(result?.text ?? '') })
      return
    }
    const byteMatch = url.pathname.match(/^\/api\/device-bytes\/([^/]+)$/)
    if (byteMatch && (req.method === 'PUT' || req.method === 'GET')) {
      const id = decodeURIComponent(byteMatch[1])
      if (!deviceQueue) {
        json(res, 404, { error: 'not running' })
        return
      }
      if (req.method === 'PUT') {
        const target = deviceQueue.downloadTarget(id)
        if (!target.ok) {
          json(res, target.status, { error: target.error || 'not running' })
          return
        }
        const declared = Number(req.headers?.['content-length'])
        if (Number.isFinite(declared)) {
          const early = prepareByteWrite(target.name, declared)
          if (!early.ok) {
            json(res, early.status, { error: early.error })
            return
          }
        } else if (!prepareByteWrite(target.name, 0).ok) {
          json(res, 415, { error: 'blocked' })
          return
        }
        const raw = await readCapped(req, RAW_MAX_BYTES, readRaw)
        if (raw.overflow || raw.buffer.length > RAW_MAX_BYTES) {
          json(res, 413, { error: 'too big' })
          return
        }
        const again = prepareByteWrite(target.name, raw.buffer.length)
        if (!again.ok) {
          json(res, again.status, { error: again.error })
          return
        }
        const saved = deviceQueue.writeDownload(id, raw.buffer)
        if (!saved.ok) {
          json(res, saved.status, { error: saved.error || 'not running' })
          return
        }
        json(res, 200, { bytes: saved.bytes })
        return
      }
      const opened = deviceQueue.uploadPath(id)
      if (!opened.ok) {
        json(res, opened.status, { error: opened.error || 'not running' })
        return
      }
      const gate = opened.akce === 'instalace'
        ? { ok: true }
        : prepareByteRead(opened.path, deviceFiles)
      if (!gate.ok) {
        json(res, gate.status, { error: gate.error })
        return
      }
      const bytes = deviceFiles.readFileSync(opened.path)
      res.writeHead(200, {
        'Content-Type': 'application/octet-stream',
        'Content-Length': bytes.length,
        'Cache-Control': 'no-store',
      })
      res.end(bytes)
      return
    }
    if (url.pathname === '/api/projects' && req.method === 'GET') {
      json(res, 200, { projects: await listProjects() })
      return
    }
    if (url.pathname === '/api/fs/raw' && req.method === 'GET') {
      const plan = rawDownloadPlan(PROJECTS_DIR, url.searchParams.get('path') || '')
      if (!plan.ok) {
        json(res, plan.status, { error: plan.error })
        return
      }
      let st
      try {
        st = await fsp.stat(plan.target)
      } catch {
        json(res, 404, { error: 'not found' })
        return
      }
      if (!st.isFile()) {
        json(res, 400, { error: 'not a file' })
        return
      }
      if (st.size > RAW_MAX_BYTES) {
        json(res, 413, { error: 'file too large' })
        return
      }
      res.writeHead(200, {
        'Content-Type': 'application/octet-stream',
        'Content-Length': st.size,
        'Cache-Control': 'no-store',
      })
      const stream = fs.createReadStream(plan.target)
      stream.on('error', () => {
        if (!res.headersSent) json(res, 500, { error: 'read failed' })
        else res.destroy()
      })
      stream.pipe(res)
      return
    }
    if (url.pathname === '/api/fs/upload' && req.method === 'POST') {
      const declared = Number(req.headers['content-length'] || 0)
      if (Number.isFinite(declared) && declared > RAW_MAX_BYTES) {
        json(res, 413, { ok: false, error: 'File is too large' })
        req.resume()
        return
      }
      const dir = url.searchParams.get('dir') || ''
      const name = url.searchParams.get('name') || ''
      const plan = uploadPlan(PROJECTS_DIR, dir, name)
      if (!plan.ok) {
        json(res, plan.status, { ok: false, error: plan.error })
        req.resume()
        return
      }
      const chunks = []
      let size = 0
      for await (const chunk of req) {
        size += chunk.length
        if (size > RAW_MAX_BYTES) {
          json(res, 413, { ok: false, error: 'File is too large' })
          req.destroy()
          return
        }
        chunks.push(chunk)
      }
      const result = await saveUpload(PROJECTS_DIR, dir, name, Buffer.concat(chunks))
      json(res, result.status || (result.ok ? 200 : 400), {
        ok: result.ok === true,
        path: result.path || '',
        name: result.name || '',
        bytes: result.bytes || 0,
        error: result.error || '',
      })
      return
    }
    if (url.pathname === '/api/fs/mkdir' && req.method === 'POST') {
      const body = await readBody(req)
      const result = await createFolder(PROJECTS_DIR, body.path || '')
      json(res, result.status || (result.ok ? 200 : 400), {
        ok: result.ok === true,
        path: result.path || '',
        created: result.created === true,
        error: result.error || '',
      })
      return
    }
    if (url.pathname === '/api/fs' && req.method === 'GET') {
      json(res, 200, await listDir(url.searchParams.get('path') || PROJECTS_DIR, {
        order: url.searchParams.get('order') || '',
      }))
      return
    }
    if (url.pathname === '/api/sessions' && req.method === 'GET') {
      json(res, 200, {
        sessions: await listSessions({
          cwd: url.searchParams.get('cwd') || undefined,
          limit: url.searchParams.get('limit') || 80,
        }),
      })
      return
    }
    if (url.pathname === '/api/commands' && req.method === 'GET') {
      json(res, 200, { commands: SLASH_COMMANDS })
      return
    }
    const hist = url.pathname.match(/^\/api\/sessions\/([^/]+)\/history$/)
    if (hist && req.method === 'GET') {
      const id = decodeURIComponent(hist[1])
      const history = await loadHistory(id, url.searchParams.get('cwd') || undefined)
      const queue = typeof queueSnapshot === 'function' ? await queueSnapshot(id) : null
      json(res, 200, {
        sessionId: id,
        ...history,
        ...(queue ? { waiting: queue.items, queueRev: queue.rev } : {}),
      })
      return
    }
    const rename = url.pathname.match(/^\/api\/sessions\/([^/]+)\/rename$/)
    if (rename && req.method === 'POST') {
      const id = decodeURIComponent(rename[1])
      const body = await readBody(req)
      const result = await renameSession({
        sessionsRoot: SESSIONS_DIR,
        sessionId: id,
        title: body.title,
      })
      json(res, result.ok ? 200 : 400, result)
      return
    }
    const remove = url.pathname.match(/^\/api\/sessions\/([^/]+)\/delete$/)
    if (remove && req.method === 'POST') {
      const id = decodeURIComponent(remove[1])
      const body = await readBody(req)
      const result = await deleteSession({
        sessionsRoot: SESSIONS_DIR,
        sessionId: id,
        confirm: body.confirm === true,
      })
      json(res, result.ok ? 200 : 400, result)
      return
    }
    if (url.pathname === '/api/sessions' && req.method === 'POST') {
      const body = await readBody(req)
      const cwd = body.cwd
      if (!cwd) {
        json(res, 400, { error: 'cwd required' })
        return
      }
      const result = await openNewSession(cwd)
      json(res, 200, { sessionId: result.sessionId, cwd, result })
      return
    }
    const load = url.pathname.match(/^\/api\/sessions\/([^/]+)\/load$/)
    if (load && req.method === 'POST') {
      const id = decodeURIComponent(load[1])
      const body = await readBody(req)
      const cwd = body.cwd
      if (sessionIsActive(readActiveRows(), id)) {
        json(res, 409, { error: OTHER_WINDOW_TEXT })
        return
      }
      const sessionAgentForLoad = await pool.agentFor(id)
      pool.touch(sessionAgentForLoad)
      const result = await sessionAgentForLoad.loadSession(id, cwd)
      json(res, 200, { sessionId: id, cwd, result })
      return
    }
    json(res, 404, { error: 'not found' })
  } catch (err) {
    console.error(err)
    json(res, 500, { error: String(err.message || err) })
  }
}
