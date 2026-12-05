/**
 * Local bridge/host configuration loader.
 * Precedence: environment variable > bridge/config.json > default.
 */
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))
export const DEFAULT_CONFIG_PATH = path.join(__dirname, 'config.json')

function cleanString(value) {
  return typeof value === 'string' ? value.trim() : ''
}

function validPort(value, fallback) {
  if (value === undefined || value === null || value === '') return fallback
  const n = Number(value)
  if (Number.isInteger(n) && n >= 1 && n <= 65535) return n
  return fallback
}

export function readConfigFile(configPath = DEFAULT_CONFIG_PATH) {
  if (!configPath || !fs.existsSync(configPath)) return {}
  const raw = fs.readFileSync(configPath, 'utf8')
  const parsed = JSON.parse(raw)
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error(`Invalid config object in ${configPath}`)
  }
  return parsed
}

export function loadLocalConfig({
  configPath = DEFAULT_CONFIG_PATH,
  env = process.env,
  homedir = os.homedir(),
  platform = process.platform,
} = {}) {
  const file = readConfigFile(configPath)
  const home = cleanString(env.USERPROFILE) || cleanString(env.HOME) || homedir
  const grokHome = cleanString(env.GROK_HOME) || cleanString(file.grokHome) || path.join(home, '.grok')
  const grokExe = platform === 'win32' ? 'grok.exe' : 'grok'
  return {
    home,
    grokHome,
    grokBin: cleanString(env.GROK_BIN) || cleanString(file.grokBin) || path.join(grokHome, 'bin', grokExe),
    projectsDir: cleanString(env.GROK_PROJECTS_DIR) || cleanString(file.projectsDir) || path.join(home, 'projects'),
    port: validPort(env.GROK_PHONE_PORT ?? file.port, 8787),
    hostPort: validPort(env.GROK_PHONE_HOST_PORT ?? file.hostPort, 8788),
    host: cleanString(env.GROK_PHONE_HOST) || cleanString(file.host) || '0.0.0.0',
    ttsLang: cleanString(env.GROK_TTS_LANG) || cleanString(file.ttsLang) || 'en',
  }
}
