import fs from 'node:fs'
import { WebSocket } from 'ws'
import { loadLocalConfig } from './local-config.mjs'

const token = (
  process.env.GROK_PHONE_TOKEN ||
  fs.readFileSync(new URL('./token.txt', import.meta.url), 'utf8')
).trim()
const port = loadLocalConfig().port
const cwd = process.argv[2] || process.cwd()
const prompt = process.argv[3] || 'Reply with exactly: PHONE_BRIDGE_OK'
const url = `ws://127.0.0.1:${port}/ws?token=${encodeURIComponent(token)}`

const ws = new WebSocket(url)
const events = []
let sessionId = null

function send(obj) {
  ws.send(JSON.stringify(obj))
}

ws.on('message', (raw) => {
  const msg = JSON.parse(String(raw))
  events.push(msg.type)
  console.log('EVT', msg.type, msg.sessionId || '', msg.message || msg.mode || msg.update?.sessionUpdate || '')
  if (msg.update?.sessionUpdate === 'agent_message_chunk') {
    process.stdout.write(msg.update.content?.text || '')
  }
  if (msg.type === 'hello') {
    send({ type: 'create', cwd, requestId: '1' })
  }
  if (msg.type === 'ready' && !sessionId) {
    sessionId = msg.sessionId
    console.log('\nSESSION', sessionId)
    send({ type: 'prompt', sessionId, cwd, text: prompt, requestId: '2' })
  }
  if (msg.type === 'turn_end') {
    console.log('\nTURN_END', JSON.stringify(msg.result || {}).slice(0, 400))
    ws.close()
  }
  if (msg.type === 'error') {
    console.error('ERROR', msg.message)
    process.exitCode = 1
    ws.close()
  }
})
ws.on('error', (err) => {
  console.error(err)
  process.exit(1)
})
setTimeout(() => {
  console.error('timeout events=', events.join(','))
  process.exit(1)
}, 180000).unref()
