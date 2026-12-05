/**
 * SuperGrok Build usage percent for the phone status bar.
 *
 * Reads weekly usage via POST grok.com GetGrokCreditsConfig with the Grok CLI
 * OAuth token from ~/.grok/auth.json. Only the whole-number percent is kept.
 */
import fsp from 'node:fs/promises'

export const AUTH_SCOPE_KEY = 'https://auth.x.ai::b1a00492-073a-47ea-816f-4c329264a828'
export const CREDITS_URL = 'https://grok.com/grok_api_v2.GrokBuildBilling/GetGrokCreditsConfig'
export const TOKEN_URL = 'https://auth.x.ai/oauth2/token'
export const CLIENT_ID = 'b1a00492-073a-47ea-816f-4c329264a828'
export const USAGE_INTERVAL_MS = 60_000
const REFRESH_SKEW_MS = 2 * 60 * 1000
const GRPC_BODY = Buffer.alloc(5)

export function authFromJson(data) {
  const row = data?.[AUTH_SCOPE_KEY]
  if (!row || typeof row !== 'object') return null
  const access = String(row.key || row.access_token || '')
  if (!access) return null
  const expiresAtMs = Date.parse(String(row.expires_at || ''))
  return {
    access,
    refresh: String(row.refresh_token || ''),
    expiresAtMs: Number.isFinite(expiresAtMs) ? expiresAtMs : 0,
  }
}

export function tokenIsFresh(auth, nowMs) {
  return auth.expiresAtMs - REFRESH_SKEW_MS > nowMs
}

/** Patch the CLI auth file. Other fields on the account stay. */
export function applyRefresh(jsonText, tokens, nowMs) {
  const data = JSON.parse(jsonText)
  const row = data[AUTH_SCOPE_KEY]
  if (!row || typeof row !== 'object') throw new Error('auth scope missing')
  const expiresAtMs = nowMs + tokens.expiresInSec * 1000
  row.key = tokens.access
  row.refresh_token = tokens.refresh
  row.expires_at = new Date(expiresAtMs).toISOString()
  return {
    text: `${JSON.stringify(data, null, 2)}\n`,
    auth: authFromJson(data),
  }
}

export async function writeAuthFile(filePath, text) {
  const tmp = `${filePath}.tmp`
  await fsp.writeFile(tmp, text, 'utf8')
  try {
    await fsp.rename(tmp, filePath)
  } catch {
    await fsp.writeFile(filePath, text, 'utf8')
  }
}

/** Access token from the CLI auth file. Refreshes it when it is near expiry. */
export async function freshGrokAccess({ readFile, writeFile, fetchImpl = fetch, now = Date.now }) {
  const text = await readFile()
  const auth = authFromJson(JSON.parse(text))
  if (!auth) throw new Error('no grok auth')
  if (tokenIsFresh(auth, now())) return auth
  if (!auth.refresh) throw new Error('grok auth expired')
  const tokens = await refreshAccessToken(auth.refresh, fetchImpl)
  const applied = applyRefresh(text, tokens, now())
  await writeFile(applied.text)
  return applied.auth
}

export async function refreshAccessToken(refreshToken, fetchImpl = fetch) {
  const res = await fetchImpl(TOKEN_URL, {
    method: 'POST',
    headers: {
      Accept: 'application/json',
      'Content-Type': 'application/x-www-form-urlencoded',
    },
    body: new URLSearchParams({
      grant_type: 'refresh_token',
      refresh_token: refreshToken,
      client_id: CLIENT_ID,
    }).toString(),
  })
  if (!res.ok) throw new Error(`usage token http ${res.status}`)
  const data = await res.json()
  if (!data.access_token) throw new Error('usage token response has no access token')
  const expiresInSec = Number(data.expires_in)
  return {
    access: String(data.access_token),
    refresh: String(data.refresh_token || refreshToken),
    expiresInSec: Number.isFinite(expiresInSec) && expiresInSec > 0 ? expiresInSec : 3600,
  }
}

function decodeVarint(buf, off) {
  let num = 0
  let shift = 0
  let i = off
  for (; i < buf.length; i++) {
    const b = buf[i]
    num += (b & 0x7f) * 2 ** shift
    if ((b & 0x80) === 0) return { value: num, next: i + 1 }
    shift += 7
    if (shift > 28) break
  }
  return { value: num, next: i }
}

function parseProtobuf(buf, depth = 0) {
  const fields = []
  let i = 0
  while (i < buf.length) {
    const tag = decodeVarint(buf, i)
    if (tag.next <= i) break
    i = tag.next
    const fieldNum = tag.value >>> 3
    const wire = tag.value & 7
    if (wire === 0) {
      const v = decodeVarint(buf, i)
      fields.push({ fieldNum, type: 'varint', value: v.value })
      i = v.next
    } else if (wire === 2) {
      const len = decodeVarint(buf, i)
      i = len.next
      const data = buf.subarray(i, i + len.value)
      i += len.value
      fields.push({
        fieldNum,
        type: 'bytes',
        nested: depth < 6 ? parseProtobuf(data, depth + 1) : undefined,
      })
    } else if (wire === 5) {
      fields.push({ fieldNum, type: 'fixed32', value: Buffer.from(buf.subarray(i, i + 4)).readUInt32LE(0) })
      i += 4
    } else if (wire === 1) {
      i += 8
    } else {
      break
    }
  }
  return fields
}

function unwrapGrpcWeb(buf) {
  const messages = []
  let i = 0
  while (i + 5 <= buf.length) {
    const len = buf.readUInt32BE(i + 1)
    i += 5
    messages.push(buf.subarray(i, i + len))
    i += len
  }
  return messages
}

function fixed32ToFloat(u32) {
  const buf = Buffer.alloc(4)
  buf.writeUInt32LE(u32 >>> 0, 0)
  return buf.readFloatLE(0)
}

/** Whole percent used, 0–100. Throws when the payload has no percent. */
export function usagePercentFromGrpc(buf) {
  const bytes = Buffer.from(buf)
  const root = unwrapGrpcWeb(bytes)[0]
  if (!root?.length) throw new Error('usage response empty')
  const config = parseProtobuf(root).find((field) => field.fieldNum === 1)?.nested
  const raw = config?.find((field) => field.fieldNum === 1)
  if (raw?.type !== 'fixed32') throw new Error('usage response has no percent')
  const value = fixed32ToFloat(raw.value)
  if (!Number.isFinite(value)) throw new Error('usage percent is not a number')
  return Math.min(100, Math.max(0, Math.round(value)))
}

export async function fetchUsagePercent(accessToken, fetchImpl = fetch) {
  const res = await fetchImpl(CREDITS_URL, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${accessToken}`,
      'content-type': 'application/grpc-web+proto',
      'x-grpc-web': '1',
      Accept: 'application/grpc-web+proto',
      Origin: 'https://grok.com',
      Referer: 'https://grok.com/?_s=usage',
    },
    body: GRPC_BODY,
  })
  if (res.status === 401) {
    const err = new Error('usage unauthorized')
    err.status = 401
    throw err
  }
  if (!res.ok) throw new Error(`usage http ${res.status}`)
  const type = res.headers.get('content-type') || ''
  if (!type.includes('grpc-web')) throw new Error('usage response is not grpc-web')
  return usagePercentFromGrpc(new Uint8Array(await res.arrayBuffer()))
}

export function createUsageWatch(opts) {
  const intervalMs = opts.intervalMs ?? USAGE_INTERVAL_MS
  const fetchImpl = opts.fetchImpl ?? fetch
  const now = opts.now ?? Date.now
  let percent = null
  let timer = null
  let inFlight = false

  async function currentAuth() {
    return freshGrokAccess({
      readFile: opts.readFile,
      writeFile: opts.writeFile,
      fetchImpl,
      now,
    })
  }

  async function readPercent() {
    let auth = await currentAuth()
    try {
      return await fetchUsagePercent(auth.access, fetchImpl)
    } catch (err) {
      if (err.status !== 401 || !auth.refresh) throw err
      const text = await opts.readFile()
      const tokens = await refreshAccessToken(auth.refresh, fetchImpl)
      const applied = applyRefresh(text, tokens, now())
      await opts.writeFile(applied.text)
      auth = applied.auth
      return fetchUsagePercent(auth.access, fetchImpl)
    }
  }

  async function tick() {
    if (inFlight) return percent
    inFlight = true
    try {
      const next = await readPercent()
      if (next !== percent) {
        percent = next
        opts.onPercent?.(percent)
      }
      return percent
    } catch (err) {
      opts.onError?.(err)
      return percent
    } finally {
      inFlight = false
    }
  }

  return {
    tick,
    start() {
      if (timer) return
      timer = setInterval(() => {
        void tick()
      }, intervalMs)
      if (typeof timer.unref === 'function') timer.unref()
      void tick()
    },
    stop() {
      if (!timer) return
      clearInterval(timer)
      timer = null
    },
    percent() {
      return percent
    },
  }
}
