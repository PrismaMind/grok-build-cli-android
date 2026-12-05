import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { EventEmitter } from 'node:events'
import { fetchVoiceList, pcmFromMessage, speechPlan, streamUrl, streamWithGrok, synthesizeSpeech, TTS_URL, VOICES_URL, voicesFromPayload } from './tts.mjs'
import { handleHttp } from './routes.mjs'
import { AUTH_SCOPE_KEY, TOKEN_URL } from './usage.mjs'

function deps(over = {}) {
  return {
    json(res, status, body) {
      res.writeHead(status)
      res.end(JSON.stringify(body))
    },
    requireAuth: () => true,
    readBody: async () => ({}),
    GROK_HOME: 'home',
    ...over,
  }
}

function call(method, pathname, extra) {
  const req = { method, url: pathname, headers: { host: 'localhost' } }
  const res = {
    status: 0,
    body: '',
    chunks: [],
    writeHead(status) { this.status = status },
    on() {},
    write(chunk) { this.chunks.push(Buffer.from(chunk)) },
    end(body) {
      if (body) this.chunks.push(Buffer.from(body))
      this.body = this.chunks.length ? Buffer.concat(this.chunks) : (body ?? '')
    },
  }
  return handleHttp(req, res, extra).then(() => res)
}

test('speech plan defaults to english and keeps the requested voice', () => {
  const plan = speechPlan({ text: '  Hello.  ', language: 'sk', voiceId: 'Ara' })
  assert.equal(plan.ok, true)
  assert.equal(plan.text, 'Hello.')
  assert.equal(plan.language, 'en')
  assert.equal(plan.voiceId, 'ara')
  assert.equal(speechPlan({ text: 'Hello' }).voiceId, 'eve')
})

test('speech plan rejects an empty text and a bad voice id and keeps a long bubble', () => {
  assert.equal(speechPlan({ text: '   ' }).ok, false)
  assert.equal(speechPlan({ text: 'Hello', voiceId: '../eve' }).error, 'unknown voice')
  const long = speechPlan({ text: 'A'.repeat(90000), voiceId: 'eve' })
  assert.equal(long.ok, true)
  assert.equal(long.text.length, 90000)
})

test('stream url asks for early pcm and leaves pace to the phone', () => {
  const url = new URL(streamUrl('Ara'))
  assert.equal(url.searchParams.get('language'), 'en')
  assert.equal(url.searchParams.get('voice'), 'Ara')
  assert.equal(url.searchParams.get('codec'), 'pcm')
  assert.equal(url.searchParams.get('optimize_streaming_latency'), '2')
  assert.equal(url.searchParams.get('speed'), null)
  assert.equal(pcmFromMessage({ type: 'audio.delta', delta: Buffer.from([9, 8]).toString('base64') })[0], 9)
  assert.equal(pcmFromMessage({ type: 'audio.done' }), null)
})

test('voice payload keeps only ids the api returned', () => {
  const voices = voicesFromPayload({
    voices: [
      { voice_id: 'Rex', name: 'Rex', tone: 'clear' },
      { voice_id: 'eve', name: 'Eve' },
      { voice_id: 'eve', name: 'dup' },
      { voice_id: 'bad id' },
    ],
  })
  assert.deepEqual(voices.map((voice) => voice.id), ['rex', 'eve'])
  assert.equal(voices[0].name, 'Rex')
  assert.equal(voices[0].tone, 'clear')
})

test('synthesize returns audio and does not echo the login', async () => {
  const seen = []
  const result = await synthesizeSpeech({
    text: 'Hello',
    language: 'en',
    voiceId: 'eve',
    accessToken: 'secret-login',
    fetchImpl: async (url, init) => {
      seen.push({ url, auth: init.headers.Authorization, body: JSON.parse(init.body) })
      return {
        ok: true,
        status: 200,
        headers: { get: () => 'audio/mpeg' },
        arrayBuffer: async () => Uint8Array.from([1, 2, 3]).buffer,
      }
    },
  })
  assert.equal(seen[0].url, TTS_URL)
  assert.equal(seen[0].auth, 'Bearer secret-login')
  assert.equal(seen[0].body.language, 'en')
  assert.equal(seen[0].body.voice_id, 'eve')
  assert.equal(result.ok, true)
  assert.equal(result.audio.length, 3)
  assert.equal(JSON.stringify(result).includes('secret-login'), false)
})

test('a rejected login is refreshed once', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tts-auth-'))
  fs.writeFileSync(path.join(dir, 'auth.json'), JSON.stringify({
    [AUTH_SCOPE_KEY]: {
      key: 'old',
      refresh_token: 'refresh-old',
      expires_at: new Date(Date.now() + 86400000).toISOString(),
    },
  }))
  let opens = 0
  const heard = []
  const connect = () => {
    opens += 1
    const ws = new EventEmitter()
    ws.send = () => {}
    ws.close = () => {}
    queueMicrotask(() => {
      if (opens === 1) {
        ws.emit('unexpected-response', null, { statusCode: 401 })
        return
      }
      ws.emit('message', JSON.stringify({
        type: 'audio.delta',
        delta: Buffer.from([9]).toString('base64'),
      }))
      ws.emit('message', JSON.stringify({ type: 'audio.done' }))
    })
    return ws
  }
  const result = await streamWithGrok(
    { text: 'Hello', language: 'en', voiceId: 'eve' },
    dir,
    (buf) => heard.push(buf[0]),
    connect,
    async (url) => {
      if (url !== TOKEN_URL) throw new Error(`unexpected ${url}`)
      return {
        ok: true,
        json: async () => ({ access_token: 'next', refresh_token: 'r2', expires_in: 3600 }),
      }
    },
  )
  fs.rmSync(dir, { recursive: true, force: true })
  assert.equal(opens, 2)
  assert.equal(result.ok, true)
  assert.equal(heard[0], 9)
})

test('tts route streams the audio bytes', async () => {
  const res = await call('POST', '/api/tts', deps({
    readBody: async () => ({ text: 'Hello', language: 'en' }),
    stream: async (plan, onAudio) => {
      assert.equal(plan.language, 'en')
      assert.equal(plan.voiceId, 'eve')
      assert.equal(plan.text, 'Hello')
      onAudio(Buffer.from('pcm'))
      return { ok: true, wrote: 3 }
    },
  }))
  assert.equal(res.status, 200)
  assert.equal(Buffer.from(res.body).toString(), 'pcm')
})

test('tts route rejects a bad voice before synthesis', async () => {
  let called = false
  const res = await call('POST', '/api/tts', deps({
    readBody: async () => ({ text: 'Hello', voiceId: 'not a voice' }),
    stream: async () => { called = true },
  }))
  assert.equal(called, false)
  assert.equal(res.status, 400)
  assert.equal(JSON.parse(res.body).error, 'unknown voice')
})

test('voices route returns the api list', async () => {
  const res = await call('GET', '/api/tts/voices', deps({
    listVoices: async () => ({ ok: true, voices: [{ id: 'leo', name: 'Leo', tone: '' }] }),
  }))
  assert.equal(res.status, 200)
  assert.equal(JSON.parse(res.body).voices[0].id, 'leo')
})

test('voice list request does not echo the login', async () => {
  const result = await fetchVoiceList({
    accessToken: 'secret-login',
    fetchImpl: async (url, init) => {
      assert.equal(url, VOICES_URL)
      assert.equal(init.headers.Authorization, 'Bearer secret-login')
      return {
        ok: true,
        status: 200,
        json: async () => ({ voices: [{ voice_id: 'sal', name: 'Sal' }] }),
      }
    },
  })
  assert.equal(result.voices[0].id, 'sal')
  assert.equal(JSON.stringify(result).includes('secret-login'), false)
})
