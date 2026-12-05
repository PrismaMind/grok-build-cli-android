import { spawn } from 'node:child_process'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import {
  ACP_REQUEST_TIMEOUT_MS,
  acpTimeoutError,
  appendJournal,
  promptRequestTimeoutMs,
  watchAgentExit,
  writeStderr,
} from './diag.mjs'
import { isExitPlanMethod, planApprovalEvent, planApprovalResult } from './plan.mjs'
import { modelStateOf } from './config.mjs'
import { AGENT_ARGS, ASK_WRITE_SHELL_DEFAULT, permissionAcpResult, permissionReply } from './permission.mjs'
import { sessionUpdateParams } from './session-update.mjs'
import { loadLocalConfig } from './local-config.mjs'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const JOURNAL = path.join(__dirname, 'bridge.jsonl')
const AGENT_ERR = path.join(__dirname, 'bridge.err.log')
const LOCAL_CONFIG = loadLocalConfig()
const HOME = LOCAL_CONFIG.home
const GROK_HOME = LOCAL_CONFIG.grokHome
const GROK_BIN = LOCAL_CONFIG.grokBin

export function promptBlocks(msg) {
  if (Array.isArray(msg?.prompt) && msg.prompt.length) {
    return msg.prompt
      .filter((block) => block && block.type === 'text' && String(block.text || '').trim())
      .map((block) => ({ type: 'text', text: String(block.text).trim() }))
  }
  const body = String(msg?.text || '').trim()
  return body ? [{ type: 'text', text: body }] : []
}

export class AcpAgent {
  constructor(args = AGENT_ARGS) {
    this.args = args
    this.leader = args.includes('--leader')
    this.proc = null
    this.buf = ''
    this.nextId = 1
    this.pending = new Map()
    this.listeners = new Set()
    this.ready = false
    this.starting = null
    this.capabilities = null
    this.bootId = 0
    this.loaded = null
    this.turn = null
    this.stopRequested = false
    this.lastStop = ''
    this.askWriteShell = ASK_WRITE_SHELL_DEFAULT
    this.permissionWait = new Map()
    this.planWait = new Map()
  }

  onUpdate(fn) {
    this.listeners.add(fn)
    return () => this.listeners.delete(fn)
  }

  emit(msg) {
    for (const fn of this.listeners) {
      try {
        fn(msg)
      } catch (err) {
        console.error('listener', err)
      }
    }
  }

  async ensure() {
    if (this.ready && this.proc && !this.proc.killed) return
    if (this.starting) return this.starting
    this.starting = this.start().finally(() => {
      this.starting = null
    })
    return this.starting
  }

  async start() {
    this.bootId += 1
    if (this.proc) {
      this.proc.stopHow = 'killed'
      this.lastStop = 'killed'
      try {
        this.proc.kill()
      } catch {
        /* ignore */
      }
    }
    this.ready = false
    this.pending.forEach((p) => p.reject(new Error('agent restart')))
    this.pending.clear()
    this.buf = ''

    this.proc = spawn(
      GROK_BIN,
      this.args,
      {
        stdio: ['pipe', 'pipe', 'pipe'],
        windowsHide: true,
        env: {
          ...process.env,
          GROK_DISABLE_AUTOUPDATER: '1',
        },
      },
    )
    this.proc.stdout.setEncoding('utf8')
    this.proc.stderr.setEncoding('utf8')
    this.proc.stdout.on('data', (chunk) => this.onStdout(chunk))
    this.proc.stderr.on('data', (chunk) => {
      const text = String(chunk).trim()
      if (text) writeStderr(AGENT_ERR, `[grok-agent] ${text.slice(0, 2000)}`)
    })
    const agentPid = this.proc.pid
    const proc = this.proc
    appendJournal(JOURNAL, { pid: agentPid, event: 'start' })
    watchAgentExit(proc, JOURNAL, (child) => child.stopHow || '')
    proc.on('exit', (code, signal) => {
      if (this.proc !== proc) return
      this.ready = false
      const err = new Error(`grok agent exited code=${code} signal=${signal}`)
      this.pending.forEach((p) => p.reject(err))
      this.pending.clear()
      this.permissionWait.clear()
      this.planWait.clear()
      this.emit({ type: 'agent_exit', code, signal })
    })

    const init = await this.request('initialize', {
      protocolVersion: 1,
      clientCapabilities: {},
      clientInfo: { name: 'grok-build-android', version: '0.1.0' },
    })
    this.capabilities = init
    this.ready = true
    const modelState = modelStateOf(init)
    if (modelState) this.emit({ type: 'models', modelState })
    console.log('ACP initialize ok', JSON.stringify(init?.agentInfo || init?.info || {}).slice(0, 300))
    return init
  }

  onStdout(chunk) {
    this.buf += chunk
    let idx
    while ((idx = this.buf.indexOf('\n')) >= 0) {
      const line = this.buf.slice(0, idx).replace(/\r$/, '')
      this.buf = this.buf.slice(idx + 1)
      if (!line.trim()) continue
      let msg
      try {
        msg = JSON.parse(line)
      } catch {
        console.error('[grok-agent-nonjson]', line.slice(0, 400))
        continue
      }
      this.onMessage(msg)
    }
  }

  onMessage(msg) {
    if (msg.id != null && (Object.hasOwn(msg, 'result') || Object.hasOwn(msg, 'error'))) {
      const p = this.pending.get(msg.id)
      if (p) {
        this.pending.delete(msg.id)
        if (msg.error) p.reject(Object.assign(new Error(msg.error.message || 'acp error'), { acp: msg.error }))
        else p.resolve(msg.result)
      }
      return
    }
    const updateParams = sessionUpdateParams(msg)
    if (updateParams) {
      this.emit({ type: 'update', params: updateParams })
      if (msg.id != null) this.respond(msg.id, {})
      return
    }
    if (msg.method === 'session/request_permission') {
      const params = msg.params || {}
      const reply = permissionReply(this.askWriteShell === true, params)
      if (!reply.wait) {
        this.respond(msg.id, reply.result)
        return
      }
      this.permissionWait.set(msg.id, params)
      const tool = params.toolCall || params.tool || {}
      this.emit({
        type: 'permission',
        acpId: msg.id,
        sessionId: params.sessionId || '',
        title: String(tool.title || params.title || 'Permission'),
        options: reply.card,
      })
      return
    }
    if (isExitPlanMethod(msg.method) && msg.id != null) {
      const params = msg.params && typeof msg.params === 'object' ? msg.params : {}
      for (const [oldId] of this.planWait) {
        try {
          this.respond(oldId, { outcome: 'cancelled' })
        } catch {
          /* the previous approval already lost its stdin */
        }
      }
      this.planWait.clear()
      this.planWait.set(msg.id, params)
      const event = planApprovalEvent(msg.id, params, this.boundSession || this.loaded?.sessionId || '')
      console.log('plan approval held', msg.method, event?.sessionId || '?')
      if (event) this.emit(event)
      return
    }
    if (msg.method && msg.id != null) {
      // Unknown server request — reject so the agent does not hang.
      this.respondError(msg.id, -32601, `unsupported ${msg.method}`)
    }
  }

  send(obj) {
    if (!this.proc?.stdin.writable) throw new Error('agent stdin closed')
    this.proc.stdin.write(JSON.stringify(obj) + '\n')
  }

  respond(id, result) {
    this.send({ jsonrpc: '2.0', id, result })
  }

  respondError(id, code, message) {
    this.send({ jsonrpc: '2.0', id, error: { code, message } })
  }

  setAskWriteShell(ask) {
    this.askWriteShell = ask === true
    if (this.askWriteShell) return
    for (const [id, params] of this.permissionWait) {
      const reply = permissionReply(false, params)
      this.respond(id, reply.result)
    }
    this.permissionWait.clear()
    this.emit({ type: 'permission_clear' })
  }

  answerPermission(requestId, optionId) {
    const result = permissionAcpResult(optionId)
    const key = [...this.permissionWait.keys()].find((id) => String(id) === String(requestId))
    if (key == null || !result) return false
    this.permissionWait.delete(key)
    this.respond(key, result)
    this.emit({ type: 'permission_clear', acpId: key })
    return true
  }

  answerPlan(requestId, outcome, feedback) {
    const result = planApprovalResult(outcome, feedback)
    const key = [...this.planWait.keys()].find((id) => String(id) === String(requestId))
    if (key == null || !result) return false
    this.planWait.delete(key)
    try {
      this.respond(key, result)
    } catch (err) {
      console.error('plan approval answer failed', err)
      return false
    }
    console.log('plan approval answered', result.outcome)
    return true
  }

  request(method, params, timeoutMs = ACP_REQUEST_TIMEOUT_MS) {
    const id = this.nextId++
    return new Promise((resolve, reject) => {
      const timer = timeoutMs > 0
        ? setTimeout(() => {
            this.pending.delete(id)
            reject(acpTimeoutError(method))
          }, timeoutMs)
        : null
      const clearTimer = () => {
        if (timer) clearTimeout(timer)
      }
      this.pending.set(id, {
        resolve: (v) => {
          clearTimer()
          resolve(v)
        },
        reject: (e) => {
          clearTimer()
          reject(e)
        },
      })
      try {
        this.send({ jsonrpc: '2.0', id, method, params })
      } catch (err) {
        clearTimer()
        this.pending.delete(id)
        reject(err)
      }
    })
  }

  rememberSession(sessionId, cwd) {
    if (!sessionId) return
    this.loaded = { sessionId, cwd, bootId: this.bootId }
  }

  async newSession(cwd) {
    await this.ensure()
    const result = await this.request('session/new', {
      cwd,
      mcpServers: [],
      _meta: { yoloMode: true },
    })
    this.rememberSession(result?.sessionId, cwd)
    return result
  }

  async loadSession(sessionId, cwd) {
    await this.ensure()
    let result
    try {
      result = await this.request('session/load', {
        sessionId,
        cwd,
        mcpServers: [],
      })
    } catch {
      result = await this.request('session/resume', {
        sessionId,
        cwd,
        mcpServers: [],
      })
    }
    this.rememberSession(sessionId, cwd)
    return result
  }

  async prompt(sessionId, text, cwd, blocks) {
    await this.ensure()
    if (!this.loaded || this.loaded.sessionId !== sessionId || this.loaded.bootId !== this.bootId) {
      if (!cwd) throw new Error('session is not loaded')
      await this.loadSession(sessionId, cwd)
    }
    const turn = { sessionId }
    let finish
    turn.done = new Promise((resolve) => {
      finish = resolve
    })
    this.turn = turn
    try {
      const params = {
        sessionId,
        prompt: promptBlocks(Array.isArray(blocks) && blocks.length ? { prompt: blocks } : { text }),
      }
      return await this.request('session/prompt', params, promptRequestTimeoutMs())
    } finally {
      finish()
      if (this.turn === turn) this.turn = null
    }
  }

  /** Soft cancel used by send-now. Does not kill the agent. */
  async cancel(sessionId) {
    await this.ensure()
    this.send({
      jsonrpc: '2.0',
      method: 'session/cancel',
      params: { sessionId },
    })
  }

  noteStop(how) {
    if (how !== 'cancelled' && how !== 'killed') return
    this.lastStop = how
    if (this.proc) this.proc.stopHow = how
  }

  /**
   * Stop the phone agent's current turn. Grok ignores session/cancel during
   * auto-compact, so if the prompt is still running after 8s, kill only this
   * bridge's child. The next prompt loads the session again.
   */
  async stopTurn(sessionId) {
    const turn = this.turn
    if (turn && (!sessionId || turn.sessionId === sessionId)) this.stopRequested = true
    try {
      if (this.ready && this.proc && !this.proc.killed) {
        this.send({
          jsonrpc: '2.0',
          method: 'session/cancel',
          params: { sessionId },
        })
      }
    } catch {
      /* a dead stdin still falls through to the kill below */
    }
    if (!turn || (sessionId && turn.sessionId !== sessionId)) {
      this.stopRequested = false
      return 'idle'
    }
    if (await waitBool(turn.done, 8000)) {
      this.noteStop('cancelled')
      appendJournal(JOURNAL, {
        pid: this.proc?.pid,
        event: 'exit',
        code: 0,
        stop: 'cancelled',
      })
      if (this.proc) this.proc.stopHow = ''
      this.lastStop = ''
      return 'cancelled'
    }
    this.noteStop('killed')
    try {
      this.proc?.kill()
    } catch {
      /* already gone */
    }
    await waitBool(turn.done, 4000)
    return 'killed'
  }

  takeStop() {
    const stopping = this.stopRequested
    this.stopRequested = false
    return stopping
  }
}

export function waitBool(promise, timeoutMs) {
  return new Promise((resolve) => {
    let done = false
    const finish = (value) => {
      if (done) return
      done = true
      clearTimeout(timer)
      resolve(value)
    }
    const timer = setTimeout(() => finish(false), timeoutMs)
    promise.then(
      () => finish(true),
      () => finish(true),
    )
  })
}
