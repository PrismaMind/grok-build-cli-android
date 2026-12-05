import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { loadLocalConfig } from './local-config.mjs'

test('loadLocalConfig falls back to defaults when config file is absent', () => {
  const missing = path.join(os.tmpdir(), `nonexistent-${Date.now()}.json`)
  const cfg = loadLocalConfig({ configPath: missing, env: {}, homedir: 'C:\\Users\\dev', platform: 'win32' })
  assert.equal(cfg.projectsDir, path.join('C:\\Users\\dev', 'projects'))
  assert.equal(cfg.grokHome, path.join('C:\\Users\\dev', '.grok'))
  assert.equal(cfg.grokBin, path.join('C:\\Users\\dev', '.grok', 'bin', 'grok.exe'))
  assert.equal(cfg.port, 8787)
  assert.equal(cfg.hostPort, 8788)
  assert.equal(cfg.host, '0.0.0.0')
  assert.equal(cfg.ttsLang, 'en')
})

test('loadLocalConfig applies config.json values and lets env override them', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-local-cfg-'))
  const file = path.join(dir, 'config.json')
  fs.writeFileSync(
    file,
    JSON.stringify({
      projectsDir: 'D:\\code',
      port: 8810,
      hostPort: 8811,
      host: '127.0.0.1',
      grokBin: 'D:\\tools\\grok.exe',
      ttsLang: 'cs',
    }),
  )
  try {
    const fromFile = loadLocalConfig({ configPath: file, env: {}, homedir: 'C:\\Users\\dev', platform: 'win32' })
    assert.equal(fromFile.projectsDir, 'D:\\code')
    assert.equal(fromFile.port, 8810)
    assert.equal(fromFile.hostPort, 8811)
    assert.equal(fromFile.host, '127.0.0.1')
    assert.equal(fromFile.grokBin, 'D:\\tools\\grok.exe')
    assert.equal(fromFile.ttsLang, 'cs')

    const withEnv = loadLocalConfig({
      configPath: file,
      env: { GROK_PROJECTS_DIR: 'E:\\work', GROK_PHONE_PORT: '8900', GROK_PHONE_HOST_PORT: '8901' },
      homedir: 'C:\\Users\\dev',
      platform: 'win32',
    })
    assert.equal(withEnv.projectsDir, 'E:\\work')
    assert.equal(withEnv.port, 8900)
    assert.equal(withEnv.hostPort, 8901)
    assert.equal(withEnv.ttsLang, 'cs')
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('loadLocalConfig throws on malformed JSON instead of silently ignoring it', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-bad-cfg-'))
  const file = path.join(dir, 'config.json')
  fs.writeFileSync(file, '{ bad json')
  try {
    assert.throws(() => loadLocalConfig({ configPath: file, env: {} }))
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})
