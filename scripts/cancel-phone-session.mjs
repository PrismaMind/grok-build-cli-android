/**
 * Ask the bridge to cancel one phone session.
 * Reads the token itself so it does not appear on the command line.
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const { default: WebSocket } = await import(pathToFileURL(path.join(root, 'bridge', 'node_modules', 'ws', 'wrapper.mjs')).href)

const sessionId = String(process.argv[2] || '')
if (!sessionId) {
  console.error('sessionId required')
  process.exit(2)
}
const token = fs.readFileSync(path.join(root, 'bridge', 'token.txt'), 'utf8').trim()
const ws = new WebSocket(`ws://127.0.0.1:8787/ws?token=${encodeURIComponent(token)}`)
const timer = setTimeout(() => process.exit(0), 8000)
ws.on('error', () => process.exit(1))
ws.on('open', () => {
  ws.send(JSON.stringify({ type: 'cancel', sessionId }))
})
ws.on('message', (raw) => {
  let msg
  try { msg = JSON.parse(String(raw)) } catch { return }
  if (msg.type === 'cancelled' || msg.type === 'stopping' || msg.type === 'error') {
    clearTimeout(timer)
    console.log(msg.type)
    ws.close()
    process.exit(0)
  }
})
