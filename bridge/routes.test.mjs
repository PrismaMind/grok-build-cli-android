import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { handleHttp } from './routes.mjs'
import { createDeviceQueue } from './device.mjs'
import { RAW_MAX_BYTES } from './files.mjs'

function deps(over = {}) {
  return {
    json(res, status, body) {
      res.writeHead(status)
      res.end(JSON.stringify(body))
    },
    requireAuth: () => true,
    serveView: async () => {},
    pool: { readyAgent: () => ({ ready: true }) },
    broadcast() {},
    appendJournal() {},
    JOURNAL: 'journal',
    listProjects: async () => [{ name: 'demo' }],
    listDir: async () => ({ entries: [] }),
    listSessions: async () => [],
    readBody: async () => ({}),
    loadHistory: async () => ({ items: [] }),
    openNewSession: async () => ({ sessionId: 's' }),
    readActiveRows: () => [],
    SLASH_COMMANDS: [{ name: '/stop', hint: 'stop' }],
    GROK_BIN: 'grok',
    GROK_HOME: 'home',
    HOST: '0.0.0.0',
    PORT: 8787,
    BOOTED_AT: 't0',
    UPDATE_DIR: 'drop',
    UPDATE_INSTALL_PS1: 'install.ps1',
    PROJECTS_DIR: 'projects',
    SESSIONS_DIR: 'sessions',
    ...over,
  }
}

function call(method, pathname, extra) {
  const req = { method, url: pathname, headers: { host: 'localhost' } }
  const res = {
    status: 0,
    body: '',
    headersSent: false,
    writeHead(status) {
      this.status = status
      this.headersSent = true
    },
    end(body) {
      this.body = body ?? ''
    },
  }
  return handleHttp(req, res, extra).then(() => res)
}

test('options answers before auth', async () => {
  const res = await call('OPTIONS', '/api/sessions', deps({ requireAuth: () => false }))
  assert.equal(res.status, 204)
})

test('health reports the bridge process', async () => {
  const res = await call('GET', '/health', deps())
  const body = JSON.parse(res.body)
  assert.equal(res.status, 200)
  assert.equal(body.ok, true)
  assert.equal(body.grokBin, 'grok')
  assert.equal(body.bootedAt, 't0')
  assert.equal(body.agentReady, true)
  assert.equal(typeof body.pid, 'number')
  assert.equal(body.restart.pending, false)
  assert.equal(body.restart.ready, false)
  assert.equal(body.restart.force, false)
  assert.equal(body.restart.busyCount, 0)
})

test('health answers when the bridge process has no local pool', async () => {
  const res = await call('GET', '/health', deps({ pool: null }))
  const body = JSON.parse(res.body)
  assert.equal(res.status, 200)
  assert.equal(body.ok, true)
  assert.equal(body.agentReady, false)
})

test('device post returns the queue text for stav', async () => {
  let seen = null
  const res = await call('POST', '/api/device', deps({
    readBody: async () => ({ akce: 'stav' }),
    deviceRequest: async (body) => {
      seen = body
      return { text: 'queue-text' }
    },
  }))
  assert.equal(res.status, 200)
  assert.equal(JSON.parse(res.body).text, 'queue-text')
  assert.equal(seen.akce, 'stav')
})

test('device post returns the queue text for prikaz', async () => {
  let seen = null
  const res = await call('POST', '/api/device', deps({
    readBody: async () => ({ akce: 'prikaz', text: 'echo hi' }),
    deviceRequest: async (body) => {
      seen = body
      return { text: 'Command exited with code 0.' }
    },
  }))
  assert.equal(res.status, 200)
  assert.equal(JSON.parse(res.body).text, 'Command exited with code 0.')
  assert.equal(seen.text, 'echo hi')
})

test('device post returns the queue text for skript', async () => {
  let seen = null
  const res = await call('POST', '/api/device', deps({
    readBody: async () => ({ akce: 'skript', text: 'echo hi' }),
    deviceRequest: async (body) => {
      seen = body
      return { text: 'Script exited with code 0.' }
    },
  }))
  assert.equal(res.status, 200)
  assert.equal(JSON.parse(res.body).text, 'Script exited with code 0.')
  assert.equal(seen.text, 'echo hi')
})

test('device post returns the queue text for snimek', async () => {
  let seen = null
  const res = await call('POST', '/api/device', deps({
    readBody: async () => ({ akce: 'snimek' }),
    deviceRequest: async (body) => {
      seen = body
      return { text: 'Screenshot saved.\nC:\\shot.png' }
    },
  }))
  assert.equal(res.status, 200)
  assert.equal(JSON.parse(res.body).text, 'Screenshot saved.\nC:\\shot.png')
  assert.equal(seen.akce, 'snimek')
})

test('device post returns the queue text for stahnout and nahrat', async () => {
  for (const akce of ['stahnout', 'nahrat']) {
    let seen = null
    const res = await call('POST', '/api/device', deps({
      readBody: async () => ({ akce, cesta: '/data/local/tmp/pozdrav.txt' }),
      deviceRequest: async (body) => {
        seen = body
        return { text: 'queue-text' }
      },
    }))
    assert.equal(res.status, 200)
    assert.equal(JSON.parse(res.body).text, 'queue-text')
    assert.equal(seen.akce, akce)
  }
})

test('device post does not run an unknown action', async () => {
  let called = false
  const res = await call('POST', '/api/device', deps({
    readBody: async () => ({ akce: 'neznama' }),
    deviceRequest: async () => {
      called = true
      return { text: 'no' }
    },
  }))
  assert.equal(res.status, 400)
  assert.equal(called, false)
})

test('missing token is unauthorized', async () => {
  const res = await call('GET', '/api/projects', deps({ requireAuth: () => false }))
  assert.equal(res.status, 401)
  assert.equal(JSON.parse(res.body).error, 'unauthorized')
})

test('projects and commands use the bridge lists', async () => {
  const projects = await call('GET', '/api/projects', deps())
  assert.deepEqual(JSON.parse(projects.body).projects, [{ name: 'demo' }])
  const commands = await call('GET', '/api/commands', deps())
  assert.equal(JSON.parse(commands.body).commands[0].name, '/stop')
})

test('folder listing passes activity order through', async () => {
  let seen = null
  const res = await call('GET', '/api/fs?path=C:%5Cwork&order=activity', deps({
    listDir: async (dir, opts) => {
      seen = { dir, opts }
      return { path: dir, entries: [] }
    },
  }))
  assert.equal(res.status, 200)
  assert.equal(seen.dir, 'C:\\work')
  assert.equal(seen.opts.order, 'activity')
})

function byteCall(method, pathname, extra, headers) {
  const req = { method, url: pathname, headers: { host: 'localhost', ...headers } }
  const res = {
    status: 0,
    body: '',
    headersSent: false,
    writeHead(status) {
      this.status = status
      this.headersSent = true
    },
    end(body) {
      this.body = body ?? ''
    },
  }
  return handleHttp(req, res, extra).then(() => res)
}

test('download bytes refuse a blocked kind and a body over the cap before reading', async () => {
  let read = false
  const blocked = await byteCall('PUT', '/api/device-bytes/1', deps({
    deviceQueue: { downloadTarget: () => ({ ok: true, name: 'clip.apk' }) },
    readRaw: () => {
      read = true
      return { overflow: false, buffer: Buffer.from('nope') }
    },
  }), { 'content-length': '4' })
  assert.equal(blocked.status, 415)
  assert.equal(read, false)

  const over = await byteCall('PUT', '/api/device-bytes/1', deps({
    deviceQueue: { downloadTarget: () => ({ ok: true, name: 'note.txt' }) },
    readRaw: () => {
      read = true
      return { overflow: false, buffer: Buffer.from('x') }
    },
  }), { 'content-length': String(RAW_MAX_BYTES + 1) })
  assert.equal(over.status, 413)
  assert.equal(read, false)
})

test('install bytes skip the copy gate and an upload of the same apk does not', async () => {
  const apk = Buffer.from('apk-bytes')
  let read = false
  const allowed = await byteCall('GET', '/api/device-bytes/1', deps({
    deviceQueue: { uploadPath: () => ({ ok: true, path: 'C:\\drop\\app.apk', akce: 'instalace' }) },
    deviceFiles: {
      readFileSync() {
        read = true
        return apk
      },
    },
  }))
  assert.equal(allowed.status, 200)
  assert.equal(read, true)
  assert.equal(Buffer.isBuffer(allowed.body) ? allowed.body.equals(apk) : String(allowed.body) === 'apk-bytes', true)

  read = false
  const blocked = await byteCall('GET', '/api/device-bytes/1', deps({
    deviceQueue: { uploadPath: () => ({ ok: true, path: 'C:\\drop\\app.apk', akce: 'nahrat' }) },
    deviceFiles: {
      statSync() {
        throw new Error('stat')
      },
      readFileSync() {
        read = true
        return apk
      },
    },
  }))
  assert.equal(blocked.status, 415)
  assert.equal(read, false)
})

test('upload bytes refuse a blocked kind and a file over the cap before reading', async () => {
  let read = false
  const blocked = await byteCall('GET', '/api/device-bytes/1', deps({
    deviceQueue: { uploadPath: () => ({ ok: true, path: 'C:\\drop\\clip.apk' }) },
    deviceFiles: {
      statSync() {
        throw new Error('stat')
      },
      readFileSync() {
        read = true
        return Buffer.from('x')
      },
    },
  }))
  assert.equal(blocked.status, 415)
  assert.equal(read, false)

  const over = await byteCall('GET', '/api/device-bytes/1', deps({
    deviceQueue: { uploadPath: () => ({ ok: true, path: 'C:\\drop\\note.txt' }) },
    deviceFiles: {
      statSync: () => ({ size: RAW_MAX_BYTES + 1, isFile: () => true }),
      readFileSync() {
        read = true
        return Buffer.from('x')
      },
    },
  }))
  assert.equal(over.status, 413)
  assert.equal(read, false)
})

test('a running download accepts bytes only for its id and after the gate', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'bytes-'))
  try {
    let id = ''
    const q = createDeviceQueue({
      send(payload) {
        id = payload.id
        return true
      },
      outputDir: dir,
      schedule() {
        return 0
      },
      clear() {},
    })
    const pending = q.request({ akce: 'stahnout', cesta: '/data/local/tmp/pozdrav.txt' })
    const wrong = await byteCall('PUT', '/api/device-bytes/999', deps({
      deviceQueue: q,
      readRaw: () => {
        throw new Error('read')
      },
    }))
    assert.equal(wrong.status, 404)
    const bytes = Buffer.from('ahoj\n')
    const ok = await byteCall('PUT', `/api/device-bytes/${id}`, deps({
      deviceQueue: q,
      readRaw: () => ({ overflow: false, buffer: bytes }),
    }), { 'content-length': String(bytes.length) })
    assert.equal(ok.status, 200)
    assert.equal(fs.readFileSync(path.join(dir, 'pozdrav.txt.part')).equals(bytes), true)
    q.onPhone({ type: 'device_result', id, ok: true, binderUp: true, length: bytes.length })
    const text = (await pending).text
    assert.equal(text.startsWith('File downloaded.'), true)
    assert.equal(fs.readFileSync(path.join(dir, 'pozdrav.txt')).equals(bytes), true)
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt.part')), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('unknown path is not found', async () => {
  const res = await call('GET', '/api/missing', deps())
  assert.equal(res.status, 404)
  assert.equal(JSON.parse(res.body).error, 'not found')
})

test('a route failure stays on the response', async () => {
  const res = await call('GET', '/api/projects', deps({
    listProjects: async () => {
      throw new Error('disk')
    },
  }))
  assert.equal(res.status, 500)
  assert.equal(JSON.parse(res.body).error, 'disk')
})
