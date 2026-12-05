/**
 * Grok text-to-speech for the phone.
 * The bridge calls api.x.ai with the PC login. The phone receives audio only.
 */
import path from 'node:path'
import fsp from 'node:fs/promises'
import WebSocket from 'ws'
import {
  applyRefresh,
  freshGrokAccess,
  refreshAccessToken,
  writeAuthFile,
} from './usage.mjs'

import { loadLocalConfig } from './local-config.mjs'

export const TTS_URL = 'https://api.x.ai/v1/tts'
export const TTS_WS = 'wss://api.x.ai/v1/tts'
export const VOICES_URL = 'https://api.x.ai/v1/tts/voices'
export const SPEECH_VOICE = 'eve'
export const SPEECH_LANGUAGE = loadLocalConfig().ttsLang
export const PCM_RATE = 24000

const VOICE_ID = /^[a-z0-9_-]{1,64}$/

/** Voice id from the phone. Blank stays on the API default. Anything else is rejected. */
export function canonicalVoice(raw) {
  const text = String(raw || '').trim().toLowerCase()
  if (!text) return SPEECH_VOICE
  return VOICE_ID.test(text) ? text : ''
}

/** Language defaults to GROK_TTS_LANG or English. The voice id is whatever the phone picked from the API list. */
export function speechPlan(body) {
  const text = String(body?.text || '').replace(/\s+$/g, '').replace(/^\s+/g, '')
  if (!text) return { ok: false, status: 400, error: 'empty text' }
  const voiceId = canonicalVoice(body?.voiceId ?? body?.voice_id)
  if (!voiceId) return { ok: false, status: 400, error: 'unknown voice' }
  return { ok: true, text, language: SPEECH_LANGUAGE, voiceId }
}

/** The TTS API is the only voice roster. Ids it does not return are not added here. */
export function voicesFromPayload(payload) {
  const rows = Array.isArray(payload?.voices) ? payload.voices : []
  const voices = []
  const seen = new Set()
  for (const row of rows) {
    const id = String(row?.voice_id || row?.id || '').trim().toLowerCase()
    if (!VOICE_ID.test(id) || seen.has(id)) continue
    seen.add(id)
    const name = String(row?.name || '').trim() || id
    const tone = String(row?.tone || row?.description || '').trim()
    voices.push({ id, name, tone })
  }
  return voices
}

/** Streaming socket. Pace above 1.5 is applied on the phone, so speed is not sent. */
export function streamUrl(voiceId, language = SPEECH_LANGUAGE) {
  const query = new URLSearchParams({
    language,
    voice: voiceId,
    codec: 'pcm',
    sample_rate: String(PCM_RATE),
    optimize_streaming_latency: '2',
  })
  return `${TTS_WS}?${query}`
}

/** One PCM chunk from a streaming event, or null when the event is not audio. */
export function pcmFromMessage(msg) {
  if (!msg || msg.type !== 'audio.delta' || typeof msg.delta !== 'string' || !msg.delta) return null
  const audio = Buffer.from(msg.delta, 'base64')
  return audio.length ? audio : null
}

export async function synthesizeSpeech({ text, language, voiceId, accessToken, fetchImpl = fetch }) {
  let res
  try {
    res = await fetchImpl(TTS_URL, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        text,
        voice_id: voiceId,
        language,
      }),
      signal: AbortSignal.timeout(45000),
    })
  } catch {
    return { ok: false, status: 502, error: 'failed to synthesize speech' }
  }
  const audio = Buffer.from(await res.arrayBuffer())
  const type = String(res.headers.get('content-type') || '').split(';')[0].trim()
  if (!res.ok || !type.startsWith('audio/')) {
    return { ok: false, status: res.status || 502, error: 'failed to synthesize speech' }
  }
  return { ok: true, status: 200, contentType: type, audio }
}

async function accessToken(grokHome, fetchImpl) {
  const authPath = path.join(grokHome, 'auth.json')
  const readFile = () => fsp.readFile(authPath, 'utf8')
  const writeFile = (text) => writeAuthFile(authPath, text)
  const auth = await freshGrokAccess({ readFile, writeFile, fetchImpl })
  return { auth, readFile, writeFile }
}

async function withGrokAuth(grokHome, fetchImpl, call) {
  let loaded
  try {
    loaded = await accessToken(grokHome, fetchImpl)
  } catch (err) {
    console.log(`tts auth failed: ${err.message || err}`)
    return { ok: false, status: 503, error: 'TTS is not signed in on the PC' }
  }
  let result = await call(loaded.auth.access)
  if (result.status === 401 && loaded.auth.refresh) {
    try {
      const text = await loaded.readFile()
      const tokens = await refreshAccessToken(loaded.auth.refresh, fetchImpl)
      const applied = applyRefresh(text, tokens, Date.now())
      await loaded.writeFile(applied.text)
      result = await call(applied.auth.access)
    } catch (err) {
      console.log(`tts refresh failed: ${err.message || err}`)
    }
  }
  return result
}

function defaultConnect(url, { headers }) {
  return new WebSocket(url, { headers })
}

/**
 * Stream PCM for the whole text. Audio chunks start before the utterance is finished.
 * `shouldStop` lets the phone hang up without waiting for the rest.
 */
export async function streamSpeech({
  text,
  voiceId,
  language,
  accessToken,
  onAudio,
  shouldStop = () => false,
  connect = defaultConnect,
}) {
  const url = streamUrl(voiceId, language)
  return await new Promise((resolve) => {
    let wrote = 0
    let settled = false
    const done = (result) => {
      if (settled) return
      settled = true
      resolve(result)
    }
    const ws = connect(url, { headers: { Authorization: `Bearer ${accessToken}` } })
    const fail = (status) => {
      try { ws.close() } catch { /* already closed */ }
      done({
        ok: false,
        status,
        wrote,
        error: 'failed to synthesize speech',
      })
    }
    ws.on('open', () => {
      const step = 4000
      for (let i = 0; i < text.length; i += step) {
        if (shouldStop()) break
        ws.send(JSON.stringify({ type: 'text.delta', delta: text.slice(i, i + step) }))
      }
      ws.send(JSON.stringify({ type: 'text.done' }))
    })
    ws.on('message', (raw) => {
      if (shouldStop()) {
        try { ws.close() } catch { /* already closed */ }
        done({ ok: wrote > 0, status: wrote > 0 ? 200 : 499, wrote })
        return
      }
      let msg
      try { msg = JSON.parse(String(raw)) } catch { return }
      if (msg.type === 'error') {
        fail(502)
        return
      }
      const pcm = pcmFromMessage(msg)
      if (pcm) {
        wrote += pcm.length
        onAudio(pcm)
      }
      if (msg.type === 'audio.done') {
        try { ws.close() } catch { /* already closed */ }
        done({
          ok: wrote > 0,
          status: wrote > 0 ? 200 : 502,
          wrote,
          error: wrote ? undefined : 'failed to synthesize speech',
        })
      }
    })
    ws.on('unexpected-response', (_req, res) => fail(res?.statusCode || 502))
    ws.on('error', () => fail(502))
    ws.on('close', () => {
      done({
        ok: wrote > 0,
        status: wrote > 0 ? 200 : 502,
        wrote,
        error: wrote ? undefined : 'failed to synthesize speech',
      })
    })
  })
}

/** One streamed reading. A rejected login is refreshed once and the socket is opened again. */
export async function streamWithGrok(plan, grokHome, onAudio, connect = defaultConnect, fetchImpl = fetch, shouldStop = () => false) {
  const result = await withGrokAuth(grokHome, fetchImpl, (access) => streamSpeech({
    text: plan.text,
    voiceId: plan.voiceId,
    language: plan.language,
    accessToken: access,
    onAudio,
    shouldStop,
    connect,
  }))
  console.log(
    `tts stream voice=${plan.voiceId} chars=${plan.text.length} status=${result.status} bytes=${result.wrote || 0}`,
  )
  return result
}

export async function fetchVoiceList({ accessToken, fetchImpl = fetch }) {
  let res
  try {
    res = await fetchImpl(VOICES_URL, {
      headers: { Authorization: `Bearer ${accessToken}` },
      signal: AbortSignal.timeout(20000),
    })
  } catch {
    return { ok: false, status: 502, error: 'failed to load voices' }
  }
  if (!res.ok) return { ok: false, status: res.status || 502, error: 'failed to load voices' }
  let payload
  try {
    payload = await res.json()
  } catch {
    return { ok: false, status: 502, error: 'failed to load voices' }
  }
  return { ok: true, status: 200, voices: voicesFromPayload(payload) }
}

/** Current voices from the TTS API. The phone stores none of its own. */
export async function listWithGrok(grokHome, fetchImpl = fetch) {
  const result = await withGrokAuth(grokHome, fetchImpl, (access) => fetchVoiceList({
    accessToken: access,
    fetchImpl,
  }))
  console.log(`tts voices status=${result.status} count=${result.voices?.length || 0}`)
  return result
}
