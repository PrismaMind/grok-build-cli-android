import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  AUTH_SCOPE_KEY,
  CREDITS_URL,
  TOKEN_URL,
  applyRefresh,
  authFromJson,
  createUsageWatch,
  tokenIsFresh,
  usagePercentFromGrpc,
} from './usage.mjs'

function fixed32(fieldNum, value) {
  const buf = Buffer.alloc(5)
  buf[0] = (fieldNum << 3) | 5
  buf.writeFloatLE(value, 1)
  return buf
}

function bytesField(fieldNum, inner) {
  return Buffer.concat([Buffer.from([(fieldNum << 3) | 2, inner.length]), inner])
}

function grpcFrame(message) {
  const frame = Buffer.alloc(5 + message.length)
  frame.writeUInt32BE(message.length, 1)
  message.copy(frame, 5)
  return frame
}

function creditsBody(percent) {
  return grpcFrame(bytesField(1, fixed32(1, percent)))
}

function authText(over = {}) {
  return JSON.stringify({
    [AUTH_SCOPE_KEY]: {
      key: 'access-old',
      refresh_token: 'refresh-old',
      expires_at: '2020-01-01T00:00:00.000Z',
      email: 'kept@example.com',
      ...over,
    },
  })
}

test('usage percent is the rounded config float', () => {
  assert.equal(usagePercentFromGrpc(creditsBody(39.4)), 39)
  assert.equal(usagePercentFromGrpc(creditsBody(39.6)), 40)
  assert.equal(usagePercentFromGrpc(creditsBody(140)), 100)
  assert.equal(usagePercentFromGrpc(creditsBody(-3)), 0)
})

test('auth keeps the account and replaces only the token', () => {
  const parsed = authFromJson(JSON.parse(authText()))
  assert.equal(parsed.access, 'access-old')
  assert.equal(tokenIsFresh(parsed, Date.parse('2026-01-01T00:00:00Z')), false)
  const applied = applyRefresh(authText(), {
    access: 'access-new',
    refresh: 'refresh-new',
    expiresInSec: 3600,
  }, Date.parse('2026-01-01T00:00:00Z'))
  const data = JSON.parse(applied.text)
  assert.equal(data[AUTH_SCOPE_KEY].key, 'access-new')
  assert.equal(data[AUTH_SCOPE_KEY].refresh_token, 'refresh-new')
  assert.equal(data[AUTH_SCOPE_KEY].email, 'kept@example.com')
  assert.equal(applied.auth.access, 'access-new')
  assert.equal(tokenIsFresh(applied.auth, Date.parse('2026-01-01T00:00:00Z')), true)
})

test('watch publishes a changed percent and refreshes a stale token', async () => {
  let stored = authText()
  const calls = []
  const published = []
  const watch = createUsageWatch({
    now: () => Date.parse('2026-01-01T00:00:00Z'),
    readFile: async () => stored,
    writeFile: async (text) => {
      stored = text
    },
    fetchImpl: async (url) => {
      calls.push(url)
      if (url === TOKEN_URL) {
        return {
          ok: true,
          json: async () => ({ access_token: 'access-new', refresh_token: 'refresh-new', expires_in: 3600 }),
        }
      }
      if (url === CREDITS_URL) {
        const body = creditsBody(39.4)
        return {
          ok: true,
          status: 200,
          headers: { get: () => 'application/grpc-web+proto' },
          arrayBuffer: async () => Uint8Array.from(body).buffer,
        }
      }
      throw new Error(`unexpected ${url}`)
    },
    onPercent: (percent) => published.push(percent),
  })
  assert.equal(await watch.tick(), 39)
  assert.deepEqual(published, [39])
  assert.equal(JSON.parse(stored)[AUTH_SCOPE_KEY].key, 'access-new')
  assert.equal(await watch.tick(), 39)
  assert.deepEqual(published, [39])
  assert.deepEqual(calls, [TOKEN_URL, CREDITS_URL, CREDITS_URL])
})
