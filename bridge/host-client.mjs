/**
 * Bridge-side client for the agent host.
 * A refused connection asks the host task once. This module never spawns grok.
 */
import net from 'node:net'
import {
  commandFrame,
  createFrameParser,
  encodeFrame,
} from './host-protocol.mjs'

export function createHostClient({
  port = 8788,
  host = '127.0.0.1',
  startTask,
  connect,
  onEvent,
  createAgent,
} = {}) {
  let asked = false
  let socket = null
  let opening = null
  let nextId = 1
  const pending = new Map()
  const held = new Set()
  void createAgent

  function open() {
    if (connect) return connect()
    return new Promise((resolve, reject) => {
      const next = net.connect({ host, port })
      const fail = (err) => {
        next.destroy()
        reject(err)
      }
      next.once('error', fail)
      next.once('connect', () => {
        next.off('error', fail)
        resolve(next)
      })
    })
  }

  function failPending(error) {
    for (const waiter of pending.values()) waiter.reject(error)
    pending.clear()
  }

  function bind(next) {
    held.add(next)
    const parse = createFrameParser((frame) => {
      if (frame.event === 'phone') {
        if (typeof onEvent === 'function') onEvent(frame.msg)
        return
      }
      const waiter = pending.get(frame.id)
      if (!waiter) return
      pending.delete(frame.id)
      if (frame.ok === false) waiter.reject(new Error(frame.error || 'host error'))
      else waiter.resolve(frame.result)
    })
    next.on('data', (chunk) => {
      try { parse(chunk) } catch { /* wait for a full line */ }
    })
    next.on('close', () => {
      held.delete(next)
      if (socket === next) socket = null
      if (socket && !socket.destroyed) return
      failPending(new Error('host closed'))
    })
    next.on('error', () => {})
    socket = next
  }

  async function connectOnce() {
    let next
    try {
      next = await open()
    } catch (err) {
      if (asked || typeof startTask !== 'function') throw err
      asked = true
      await startTask()
      next = await open()
    }
    if (socket && !socket.destroyed) {
      next.destroy()
      return socket
    }
    bind(next)
    return socket
  }

  // The host keeps the first socket and rejects every other op on a second one.
  // Two overlapping requests must not open that second socket.
  function socketFor() {
    if (socket && !socket.destroyed) return Promise.resolve(socket)
    if (!opening) opening = connectOnce().finally(() => { opening = null })
    return opening
  }

  function releaseOurs() {
    const open = [...held]
    held.clear()
    socket = null
    return Promise.all(open.map((next) => new Promise((resolve) => {
      if (next.destroyed) {
        resolve()
        return
      }
      next.once('close', resolve)
      next.destroy()
    })))
  }

  function send(op, fields) {
    return socketFor().then((current) => new Promise((resolve, reject) => {
      const id = nextId++
      pending.set(id, { resolve, reject })
      current.write(encodeFrame(commandFrame(id, op, fields)))
    }))
  }

  async function request(op, fields = {}) {
    try {
      return await send(op, fields)
    } catch (err) {
      if (err.message !== 'host has a client') throw err
      await releaseOurs()
      return await send(op, fields)
    }
  }

  return {
    request,
    asked: () => asked,
    close() {
      const open = [...held]
      held.clear()
      socket = null
      for (const next of open) next.end()
    },
  }
}
