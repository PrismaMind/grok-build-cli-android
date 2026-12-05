/**
 * Continue one phone session through the bridge websocket.
 * A separate `grok --resume` is not the phone agent, so the phone never sees it.
 * The token is read here and is not put on the command line.
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const { default: WebSocket } = await import(pathToFileURL(path.join(root, 'bridge', 'node_modules', 'ws', 'wrapper.mjs')).href)

const jobPath = path.join(root, 'bridge', 'resume-after-restart.json')
const job = JSON.parse(fs.readFileSync(jobPath, 'utf8'))
const sessionId = String(job.sessionId || '')
const cwd = String(job.cwd || '')
const text = String(job.prompt || '').trim()
if (!sessionId || !cwd || !text) {
  console.error('resume job needs sessionId, cwd, and prompt')
  process.exit(2)
}

const token = fs.readFileSync(path.join(root, 'bridge', 'token.txt'), 'utf8').trim()
const ws = new WebSocket(`ws://127.0.0.1:8787/ws?token=${encodeURIComponent(token)}`)
const timer = setTimeout(() => {
  console.error('resume timed out before the phone session started')
  process.exit(1)
}, 45000)

function finish(code) {
  clearTimeout(timer)
  ws.close()
  process.exit(code)
}

ws.on('error', (err) => {
  console.error(err?.message || err)
  finish(1)
})
ws.on('open', () => {
  ws.send(JSON.stringify({ type: 'prompt', sessionId, cwd, text }))
})
ws.on('message', (raw) => {
  let msg
  try { msg = JSON.parse(String(raw)) } catch { return }
  if (msg.sessionId && msg.sessionId !== sessionId) return
  if (msg.type === 'error') {
    console.error(msg.error || msg.message || 'resume rejected')
    finish(1)
  }
  if (msg.type === 'turn_start' || msg.type === 'prompt_queued') {
    console.log(msg.type)
    finish(0)
  }
})
