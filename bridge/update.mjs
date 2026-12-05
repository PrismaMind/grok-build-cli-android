/**
 * Phone self-update drop.
 * The phone reads latest.json and can download the APK over GET /api/update/apk
 * to install it via Shizuku. An optional ADB install script fallback can be
 * configured via GROK_PHONE_UPDATE_INSTALL_PS1.
 */
import fs from 'node:fs'
import fsp from 'node:fs/promises'
import path from 'node:path'
import crypto from 'node:crypto'
import { spawn } from 'node:child_process'

export const PHONE_PACKAGE = 'ai.grokbuild.phone'
export const PHONE_ACTIVITY = 'ai.grokbuild.phone/.MainActivity'
export const INSTALL_TIMEOUT_MS = 180_000

export function resolveDropApk(dir, apkName) {
  const name = String(apkName || '')
  if (!name || name !== path.basename(name)) return null
  if (name.includes('..')) return null
  if (!name.toLowerCase().endsWith('.apk')) return null
  const root = path.resolve(dir)
  const full = path.resolve(root, name)
  const prefix = root.endsWith(path.sep) ? root : `${root}${path.sep}`
  if (full !== root && !full.startsWith(prefix)) return null
  return full
}

export async function readUpdateManifest(dir) {
  const file = path.join(dir, 'latest.json')
  let raw
  try {
    raw = await fsp.readFile(file, 'utf8')
  } catch {
    return { ok: false, error: 'latest.json is missing' }
  }
  let body
  try {
    body = JSON.parse(raw)
  } catch {
    return { ok: false, error: 'latest.json is not valid JSON' }
  }
  const versionCode = Number(body.versionCode)
  const versionName = String(body.versionName || '').trim()
  const apkName = String(body.apkName || '').trim()
  if (!Number.isInteger(versionCode) || versionCode < 1 || !versionName || !apkName) {
    return { ok: false, error: 'latest.json is missing versionCode, versionName, or apkName' }
  }
  const apkPath = resolveDropApk(dir, apkName)
  if (!apkPath) return { ok: false, error: 'apkName must be an .apk file inside the drop folder' }
  let stat
  try {
    stat = await fsp.stat(apkPath)
  } catch {
    return { ok: false, error: 'APK is missing from the drop folder' }
  }
  if (!stat.isFile() || stat.size < 1) return { ok: false, error: 'APK in the drop folder is empty' }
  const expectedSize = Number(body.size)
  if (Number.isFinite(expectedSize) && expectedSize > 0 && expectedSize !== stat.size) {
    return { ok: false, error: 'APK size does not match latest.json' }
  }
  return {
    ok: true,
    packageName: String(body.package || PHONE_PACKAGE),
    versionCode,
    versionName,
    size: stat.size,
    sha256: String(body.sha256 || '').toLowerCase(),
    apkName,
    apkPath,
  }
}

export function publicUpdateView(manifest) {
  if (!manifest?.ok) {
    return { available: false, error: manifest?.error || 'update drop is not available' }
  }
  return {
    available: true,
    package: manifest.packageName,
    versionCode: manifest.versionCode,
    versionName: manifest.versionName,
    size: manifest.size,
    sha256: manifest.sha256,
    apkName: manifest.apkName,
  }
}

export function installCommand(scriptPath, apkPath, deviceName = process.env.GROK_PHONE_DEVICE_NAME || '') {
  const args = ['-NoProfile', '-File', scriptPath]
  if (deviceName) args.push('-PhoneDeviceName', deviceName)
  args.push('-Apk', apkPath)
  return { file: 'pwsh', args }
}

export function adbExe() {
  const local = process.env.LOCALAPPDATA || ''
  if (local) {
    const candidate = path.join(local, 'Android', 'Sdk', 'platform-tools', 'adb.exe')
    if (fs.existsSync(candidate)) return candidate
  }
  return 'adb'
}

export function launchCommand(serial, adb = adbExe()) {
  return {
    file: adb,
    args: ['-s', serial, 'shell', 'am', 'start', '-n', PHONE_ACTIVITY],
  }
}

/** Map one installer line to a step. Unknown lines stay put. */
export function progressFromInstallLine(line) {
  const text = String(line || '')
  if (text.includes('CELLULAR_PORT_TRY') || text.includes('TAILSCALE_ADB')) {
    return { phase: 'connect', fraction: 0.22, label: 'Connecting to phone' }
  }
  if (text.includes('REMOTE_SESSION_OK')) {
    return { phase: 'push', fraction: 0.32, label: 'Uploading APK' }
  }
  if (text.includes('ADB_PUSH_DEST=')) {
    return { phase: 'install', fraction: 0.78, label: 'Installing package' }
  }
  if (text.includes('PM_INSTALL=Success')) {
    return { phase: 'launch', fraction: 0.92, label: 'Launching app' }
  }
  if (text.includes('PM_INSTALL=')) {
    return { phase: 'error', fraction: 0.78, label: 'Package install failed' }
  }
  return null
}

export function mergeInstallFraction(current, incoming) {
  const next = Number(incoming)
  if (!Number.isFinite(next)) return Number.isFinite(current) ? current : 0
  const clamped = Math.min(1, Math.max(0, next))
  if (!Number.isFinite(current) || current < 0) return clamped
  return Math.max(current, clamped)
}

export function parseInstallTranscript(text, code) {
  const raw = String(text || '')
  const serialMatch = raw.match(/REMOTE_SESSION_OK serial=(\S+)/)
  const destMatch = raw.match(/ADB_PUSH_DEST=(\S+)/)
  const pmMatch = raw.match(/PM_INSTALL=([^\r\n]+)/)
  const serial = serialMatch ? serialMatch[1] : ''
  const dest = destMatch ? destMatch[1] : ''
  const pm = pmMatch ? pmMatch[1].trim() : ''
  const tailscale = /^\d+\.\d+\.\d+\.\d+:\d+$/.test(serial)
  const ok = code === 0 && tailscale && pm === 'Success' && dest.startsWith('/data/local/tmp/')
  let error = ''
  if (!ok) {
    const plain = raw.replace(/\u001b\[[0-9;]*m/g, '')
    const lines = plain.split(/\r?\n/).map((line) => line.trim()).filter(Boolean)
    const cause = lines.find((line) => /cellular connect failed for \d|Could not resolve phone/i.test(line))
    if (plain.includes('TIMEOUT')) error = 'install timed out'
    else if (!serial && cause) error = cause.slice(0, 300)
    else if (!serial && /cellular connect failed/i.test(plain)) error = 'wireless debugging failed to connect'
    else if (!tailscale) error = 'adb did not finish on a Tailscale serial'
    else if (pm && pm !== 'Success') error = pm
    else error = lines.slice(-3).join(' ').slice(0, 300) || 'install failed'
  }
  return { ok, serial, dest, pm, error }
}

export function runProcess(cmd, { timeoutMs = INSTALL_TIMEOUT_MS, onLine } = {}) {
  return new Promise((resolve) => {
    let child
    try {
      child = spawn(cmd.file, cmd.args, { windowsHide: true })
    } catch (err) {
      resolve({ code: 127, text: String(err?.message || err) })
      return
    }
    let out = ''
    let carry = ''
    let settled = false
    const emitLines = (flush) => {
      if (typeof onLine !== 'function') {
        carry = ''
        return
      }
      let idx
      while ((idx = carry.indexOf('\n')) >= 0) {
        const line = carry.slice(0, idx).replace(/\r$/, '')
        carry = carry.slice(idx + 1)
        if (line) onLine(line)
      }
      if (flush && carry.trim()) {
        onLine(carry.replace(/\r$/, ''))
        carry = ''
      }
    }
    const finish = (code) => {
      if (settled) return
      settled = true
      clearTimeout(timer)
      emitLines(true)
      resolve({ code, text: out })
    }
    const timer = setTimeout(() => {
      out += '\nTIMEOUT'
      try {
        child.kill()
      } catch {
        /* already gone */
      }
      finish(124)
    }, timeoutMs)
    const take = (chunk) => {
      const text = chunk.toString()
      out += text
      carry += text
      if (out.length > 16_000) out = out.slice(-16_000)
      emitLines(false)
    }
    child.stdout?.on('data', take)
    child.stderr?.on('data', take)
    child.on('error', (err) => {
      out += `\n${err.message || err}`
      finish(127)
    })
    child.on('close', (code) => {
      finish(code ?? 1)
    })
  })
}

export async function fileSha256(filePath) {
  const hash = crypto.createHash('sha256')
  await new Promise((resolve, reject) => {
    const stream = fs.createReadStream(filePath)
    stream.on('data', (chunk) => hash.update(chunk))
    stream.on('error', reject)
    stream.on('end', resolve)
  })
  return hash.digest('hex')
}

export async function installDroppedApk({
  dir,
  scriptPath,
  run = runProcess,
  launch = runProcess,
  timeoutMs = INSTALL_TIMEOUT_MS,
  onProgress,
} = {}) {
  const started = Date.now()
  let fraction = -1
  const report = (phase, next, label) => {
    fraction = mergeInstallFraction(fraction, next)
    onProgress?.({ phase, fraction, label })
  }
  const manifest = await readUpdateManifest(dir)
  if (!manifest.ok) {
    report('error', 0.08, manifest.error || 'update drop is not available')
    return { ok: false, error: manifest.error }
  }
  report('check', 0.08, 'Verifying package')
  if (manifest.sha256) {
    const actual = await fileSha256(manifest.apkPath)
    if (actual !== manifest.sha256) {
      report('error', 0.08, 'APK sha256 does not match latest.json')
      return { ok: false, error: 'APK sha256 does not match latest.json' }
    }
  }
  if (!scriptPath) {
    report('error', 0.08, 'ADB fallback script is not configured (set GROK_PHONE_UPDATE_INSTALL_PS1)')
    return { ok: false, error: 'ADB fallback script is not configured (set GROK_PHONE_UPDATE_INSTALL_PS1)' }
  }
  try {
    await fsp.access(scriptPath)
  } catch {
    report('error', 0.08, 'ADB install script not found')
    return { ok: false, error: 'ADB install script not found' }
  }
  report('connect', 0.18, 'Connecting to phone')
  const ran = await run(installCommand(scriptPath, manifest.apkPath), {
    timeoutMs,
    onLine(line) {
      const step = progressFromInstallLine(line)
      if (step) report(step.phase, step.fraction, step.label)
    },
  })
  for (const line of String(ran.text || '').split(/\r?\n/)) {
    const step = progressFromInstallLine(line)
    if (step) report(step.phase, step.fraction, step.label)
  }
  const parsed = parseInstallTranscript(ran.text, ran.code)
  if (!parsed.ok) {
    report('error', fraction, parsed.error)
    return {
      ok: false,
      error: parsed.error,
      versionCode: manifest.versionCode,
      versionName: manifest.versionName,
      elapsedMs: Date.now() - started,
    }
  }
  report('launch', 0.92, 'Launching app')
  let launched = false
  try {
    const startedApp = await launch(launchCommand(parsed.serial), { timeoutMs: 20_000 })
    launched = startedApp.code === 0
  } catch {
    launched = false
  }
  report('done', 1, 'Done')
  return {
    ok: true,
    versionCode: manifest.versionCode,
    versionName: manifest.versionName,
    serial: parsed.serial,
    dest: parsed.dest,
    pm: 'Success',
    launched,
    elapsedMs: Date.now() - started,
  }
}
