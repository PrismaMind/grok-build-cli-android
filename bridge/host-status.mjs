import net from 'node:net'
import { commandFrame, createFrameParser, encodeFrame } from './host-protocol.mjs'

const port = Number(process.argv[2] || 8788)
if (!Number.isInteger(port) || port < 1 || port > 65535) process.exit(1)
const socket = net.connect({ host: '127.0.0.1', port })
const parse = createFrameParser((frame) => {
  if (frame.id !== 1) return
  process.stdout.write(JSON.stringify(frame.result || frame))
  socket.end()
  process.exit(frame.ok === false ? 1 : 0)
})
socket.on('data', (chunk) => {
  try { parse(chunk) } catch { /* wait */ }
})
socket.on('error', () => process.exit(1))
socket.on('connect', () => {
  socket.write(encodeFrame(commandFrame(1, 'status')))
})
setTimeout(() => process.exit(1), 5000)
