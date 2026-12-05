/**
 * Device requests from an agent on the PC.
 * One request runs at a time. The limit starts when the phone starts the work.
 * Command text is shaped here. This module does not start ADB or wireless debugging.
 */
import { spawnSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { BLOCKED_EXT, RAW_MAX_BYTES, isBlockedExt } from './files.mjs'

const sentences = JSON.parse(
  fs.readFileSync(new URL('./device-sentences.json', import.meta.url), 'utf8'),
)

/** Seconds after the limit for the phone to stop the script and delete its directory. */
export const DEVICE_GRACE_SECONDS = 15
export const OUTPUT_BEGINNING_BYTES = 8 * 1024

const GROK_PACKAGE = 'ai.grokbuild.phone'
const SHIZUKU_PACKAGE = 'moe.shizuku.privileged.api'
const INSTALL_SHAPES = [
  /(?:^|[;&|\n]\s*)pm\s+install(?:\s|$)/,
  /(?:^|[;&|\n]\s*)cmd\s+package\s+install(?:\s|$)/,
]
const UNINSTALL_SHAPES = [
  /(?:^|[;&|\n]\s*)pm\s+uninstall(?:\s|$)/,
  /(?:^|[;&|\n]\s*)cmd\s+package\s+uninstall(?:\s|$)/,
]

export function deviceSentences() {
  return sentences
}

export function deviceAction(body) {
  const akce = String(body?.akce || '').trim().toLowerCase()
  if (
    akce === 'stav' || akce === 'prikaz' || akce === 'skript' || akce === 'snimek' ||
    akce === 'stahnout' || akce === 'nahrat' || akce === 'instalace' ||
    akce === 'prvky' || akce === 'klepnout' || akce === 'psat' ||
    akce === 'klavesa' || akce === 'gesto' || akce === 'cekat'
  ) return akce
  return null
}

const OVLADANI_ACTIONS = ['prvky', 'klepnout', 'psat', 'klavesa', 'gesto', 'cekat']

const KEY_NAMES = new Map([
  ['back', 'zpet'],
  ['zpět', 'zpet'],
  ['zpet', 'zpet'],
  ['home', 'domu'],
  ['domů', 'domu'],
  ['domu', 'domu'],
  ['overview', 'prehled'],
  ['přehled', 'prehled'],
  ['prehled', 'prehled'],
  ['enter', 'enter'],
])

const GESTURE_NAMES = new Map([
  ['up', 'nahoru'],
  ['nahoru', 'nahoru'],
  ['down', 'dolu'],
  ['dolů', 'dolu'],
  ['dolu', 'dolu'],
  ['left', 'doleva'],
  ['doleva', 'doleva'],
  ['right', 'doprava'],
  ['doprava', 'doprava'],
  ['drag', 'misto'],
  ['misto', 'misto'],
])

const OVLADANI_FORBIDDEN = {
  prvky: ['text', 'cesta', 'slozka', 'id', 'poradi', 'misto', 'cil', 'pole', 'klavesa', 'gesto', 'otevrit', 'strict'],
  klepnout: ['cesta', 'slozka', 'ulozitDo', 'cast', 'konec', 'celyStrom', 'pole', 'klavesa', 'gesto', 'cil', 'otevrit', 'strict'],
  psat: ['cesta', 'slozka', 'ulozitDo', 'cast', 'konec', 'celyStrom', 'id', 'poradi', 'misto', 'cil', 'klavesa', 'gesto', 'otevrit', 'strict'],
  klavesa: ['text', 'cesta', 'slozka', 'ulozitDo', 'cast', 'konec', 'celyStrom', 'id', 'poradi', 'misto', 'cil', 'pole', 'gesto', 'otevrit', 'strict'],
  gesto: ['text', 'cesta', 'slozka', 'ulozitDo', 'cast', 'konec', 'celyStrom', 'id', 'poradi', 'pole', 'klavesa', 'otevrit', 'strict'],
  cekat: ['cesta', 'slozka', 'ulozitDo', 'cast', 'konec', 'celyStrom', 'id', 'poradi', 'misto', 'cil', 'pole', 'klavesa', 'gesto', 'otevrit', 'strict'],
}

export function isOvladani(akce) {
  return OVLADANI_ACTIONS.includes(akce)
}

export function knownKey(value) {
  return KEY_NAMES.get(String(value ?? '').trim().toLowerCase()) || null
}

export function knownGesture(value) {
  return GESTURE_NAMES.get(String(value ?? '').trim().toLowerCase()) || null
}

export function commandOutputDir() {
  const home = process.env.USERPROFILE || os.homedir()
  return path.join(home, '.grok', 'phone-agent-output')
}

function limitSecondsFor(akce, casSekund) {
  const fallback = sentences[akce].limitSeconds
  const n = Number(casSekund)
  if (!Number.isInteger(n) || n <= 0) return fallback
  return n
}

function englishCount(n, singular, plural) {
  return `${n} ${n === 1 ? singular : plural}`
}

export function formatLimit(seconds) {
  const n = Math.floor(Number(seconds))
  if (!Number.isFinite(n) || n <= 0) return formatLimit(sentences.stav.limitSeconds)
  if (n % 60 === 0) return englishCount(n / 60, 'minute', 'minutes')
  return englishCount(n, 'second', 'seconds')
}

export function stavLimitSeconds(casSekund) {
  return limitSecondsFor('stav', casSekund)
}

export function prikazLimitSeconds(casSekund) {
  return limitSecondsFor('prikaz', casSekund)
}

export function noPhoneText(akce = 'stav') {
  return sentences[akce]?.noPhone || sentences.stav.noPhone
}

/** Script text, or the missing-file / empty sentence. A file is read here. */
export function scriptSource(body, files = fs) {
  const cesta = String(body?.cesta ?? '').trim()
  if (cesta) {
    let info
    try {
      info = files.statSync(cesta)
    } catch (err) {
      if (err && err.code === 'ENOENT') return { error: sentences.skript.missingFile }
      throw err
    }
    if (!info.isFile()) return { error: sentences.skript.missingFile }
    const text = files.readFileSync(cesta, 'utf8')
    if (String(text).trim() === '') return { error: sentences.skript.empty }
    return { text }
  }
  const text = String(body?.text ?? '')
  if (text.trim() === '') return { error: sentences.skript.empty }
  return { text }
}

export function emptyCommandText(text) {
  if (String(text ?? '').trim() !== '') return null
  return sentences.prikaz.empty
}

/** Command text, or a file read the same way as a script. `$` stays as it is in the file. */
export function commandSource(body, files = fs) {
  const cesta = String(body?.cesta ?? '').trim()
  if (cesta) {
    const source = scriptSource({ cesta }, files)
    if (source.error === sentences.skript.empty) return { error: sentences.prikaz.empty }
    return source
  }
  const text = String(body?.text ?? '')
  if (text.trim() === '') return { error: sentences.prikaz.empty }
  return { text }
}

export function stavBusyText() {
  return sentences.stav.busy
}

export function timeoutText(akce, seconds) {
  const row = sentences[akce]
  if (!row?.timeout) return ''
  return row.timeout.replaceAll('{limit}', formatLimit(seconds))
}

export function stavText({ binderUp, controlOn = false, name = '', pkg = '' } = {}) {
  if (!binderUp) return sentences.stav.noShizuku
  const template = controlOn ? sentences.stav.controlOn : sentences.stav.controlOff
  return template.replaceAll('{name}', name).replaceAll('{package}', pkg)
}

function mentionsPackage(command, packageName) {
  const escaped = packageName.replaceAll('.', '\\.')
  return new RegExp(`(?:^|[\\s'"])${escaped}(?:$|[\\s'"])`).test(command)
}

/** The four install and uninstall shapes aimed at the two protected packages. */
export function commandLock(text) {
  const command = String(text ?? '')
  const grok = mentionsPackage(command, GROK_PACKAGE)
  const shizuku = mentionsPackage(command, SHIZUKU_PACKAGE)
  if (!grok && !shizuku) return null
  if (UNINSTALL_SHAPES.some((shape) => shape.test(command))) return 'uninstall'
  if (!INSTALL_SHAPES.some((shape) => shape.test(command))) return null
  if (grok) return 'grok-install'
  return 'shizuku-install'
}

export function lockText(lock) {
  if (lock === 'grok-install') return sentences.prikaz.lockGrokInstall
  if (lock === 'shizuku-install') return sentences.prikaz.lockShizukuInstall
  if (lock === 'uninstall') return sentences.prikaz.lockUninstall
  return ''
}

function visibleOutput(stdout, stderr, ordered) {
  if (ordered != null && String(ordered) !== '') return String(ordered)
  const out = String(stdout ?? '')
  const err = String(stderr ?? '')
  if (out && err) return `${out}\n${err}`
  return out || err
}

function markedStreams(stdout, stderr) {
  return `--- stdout ---\n${stdout ?? ''}\n--- stderr ---\n${stderr ?? ''}\n`
}

function outputLines(stdout, stderr, ordered) {
  const visible = visibleOutput(stdout, stderr, ordered)
  if (!visible) return []
  return visible.split(/\r?\n/)
}

function utf8Beginning(text, maxBytes) {
  const buf = Buffer.from(text, 'utf8')
  if (buf.length <= maxBytes) return { text, truncated: false }
  let end = maxBytes
  while (end > 0 && (buf[end] & 0b11000000) === 0b10000000) end -= 1
  return { text: buf.subarray(0, end).toString('utf8'), truncated: true }
}

function normalizePart(part) {
  if (!part || typeof part !== 'object') return null
  if (part.druh === 'poslednich') return { druh: 'poslednich', pocet: Number(part.pocet) }
  if (part.druh === 'radky') return { druh: 'radky', od: Number(part.od), do: Number(part.do) }
  if (part.druh === 'obsahuje') return { druh: 'obsahuje', text: String(part.text ?? '') }
  return null
}

function declaredParts(cast) {
  if (Array.isArray(cast)) return cast.map(normalizePart).filter(Boolean)
  if (!cast || typeof cast !== 'object') return []
  if (cast.druh) {
    const one = normalizePart(cast)
    return one ? [one] : []
  }
  const parts = []
  if (cast.poslednich != null) parts.push({ druh: 'poslednich', pocet: Number(cast.poslednich) })
  if (cast.radky != null) {
    const radky = cast.radky
    if (Array.isArray(radky)) parts.push({ druh: 'radky', od: Number(radky[0]), do: Number(radky[1]) })
    else parts.push({ druh: 'radky', od: Number(radky.od), do: Number(radky.do) })
  }
  if (cast.obsahuje != null) parts.push({ druh: 'obsahuje', text: String(cast.obsahuje) })
  return parts
}

function selectPart(lines, part) {
  if (part.druh === 'poslednich') {
    const n = part.pocet
    if (!Number.isInteger(n) || n <= 0) return null
    if (lines.length === 0) return []
    return lines.slice(-n)
  }
  if (part.druh === 'radky') {
    const od = part.od
    const to = part.do
    if (!Number.isInteger(od) || !Number.isInteger(to) || od <= 0 || to < od) return null
    if (od > lines.length) return null
    const slice = lines.slice(od - 1, to)
    return slice.length ? slice : null
  }
  if (part.druh === 'obsahuje') {
    if (!part.text) return null
    const found = lines.filter((line) => line.includes(part.text))
    return found.length ? found : null
  }
  return null
}

function safeId(id) {
  return String(id || 'x').replace(/[^A-Za-z0-9._-]/g, '') || 'x'
}

function outputFilePath(dir, id) {
  return path.join(dir, `${safeId(id)}.txt`)
}

const PNG_SIGNATURE = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])

function pngPaths(dir, id) {
  const name = `snimek-${safeId(id)}`
  return {
    part: path.join(dir, `${name}.png.part`),
    dest: path.join(dir, `${name}.png`),
  }
}

function removePng(dir, id) {
  const names = pngPaths(dir, id)
  fs.rmSync(names.part, { force: true })
  fs.rmSync(names.dest, { force: true })
}

function decodeBase64(text) {
  const raw = String(text ?? '')
  if (raw.length === 0 || raw.length % 4 !== 0) return null
  if (!/^[A-Za-z0-9+/]+={0,2}$/.test(raw)) return null
  const buf = Buffer.from(raw, 'base64')
  if (buf.length === 0 || buf.toString('base64') !== raw) return null
  return buf
}

function isPngBuffer(buf) {
  return Buffer.isBuffer(buf)
    && buf.length >= PNG_SIGNATURE.length
    && buf.subarray(0, PNG_SIGNATURE.length).equals(PNG_SIGNATURE)
}

function writePng(dir, id, bytes) {
  const names = pngPaths(dir, id)
  try {
    fs.mkdirSync(dir, { recursive: true })
    fs.writeFileSync(names.part, bytes)
    fs.rmSync(names.dest, { force: true })
    fs.renameSync(names.part, names.dest)
    return path.resolve(names.dest)
  } catch {
    removePng(dir, id)
    return null
  }
}

function snimekFailed(stderr, id, outputDir) {
  removePng(outputDir, id)
  const row = sentences.snimek
  const phone = String(stderr ?? '')
  if (phone === '') return { text: `${row.failed}\n${row.failedNext}`, file: null }
  const cut = utf8Beginning(phone, OUTPUT_BEGINNING_BYTES)
  let file = null
  if (cut.truncated) {
    try {
      fs.mkdirSync(outputDir, { recursive: true })
      file = outputFilePath(outputDir, id)
      fs.writeFileSync(file, markedStreams('', phone), 'utf8')
    } catch {
      file = null
    }
  }
  const chunks = [row.failed]
  if (cut.text) chunks.push(cut.text)
  if (cut.truncated && file) chunks.push(sentences.prikaz.truncated + file)
  chunks.push(row.failedNext)
  return { text: chunks.join('\n'), file }
}

/**
 * The screenshot reply the agent reads.
 * A PNG is renamed into place only after the whole write. A limit or a failure leaves neither file.
 */
export function snimekReply({
  timedOut = false,
  binderUp = true,
  ok = false,
  pngBase64 = '',
  stderr = '',
  limitSeconds,
  id = '1',
  outputDir = commandOutputDir(),
} = {}) {
  const limit = limitSeconds ?? sentences.snimek.limitSeconds
  if (timedOut) {
    removePng(outputDir, id)
    return { text: timeoutText('snimek', limit), file: null }
  }
  if (binderUp === false) {
    removePng(outputDir, id)
    return { text: sentences.snimek.noShizuku, file: null }
  }
  const bytes = ok === true ? decodeBase64(pngBase64) : null
  if (bytes && isPngBuffer(bytes)) {
    const saved = writePng(outputDir, id, bytes)
    if (saved) return { text: `${sentences.snimek.saved}\n${saved}`, file: saved }
  }
  return snimekFailed(stderr, id, outputDir)
}

/**
 * The command reply the agent reads.
 * A short result stays in the text. A long one keeps the whole output in a file.
 */
export function commandReply({
  akce = 'prikaz',
  code = null,
  stdout = '',
  stderr = '',
  timedOut = false,
  binderUp = true,
  locked = null,
  limitSeconds,
  cast = null,
  ulozitDo = '',
  id = '1',
  ordered = null,
  outputDir = commandOutputDir(),
} = {}) {
  const row = sentences[akce] || sentences.prikaz
  const limit = limitSeconds ?? row.limitSeconds
  const output = sentences.prikaz
  if (binderUp === false) return { text: row.noShizuku, file: null }
  const lock = locked || null
  if (lock) return { text: lockText(lock), file: null }

  const parts = declaredParts(cast)
  const lines = outputLines(stdout, stderr, ordered)
  const whole = visibleOutput(stdout, stderr, ordered)
  let body = whole
  let missing = false
  if (parts.length >= 2) body = whole
  else if (parts.length === 1) {
    const selected = selectPart(lines, parts[0])
    if (selected == null) {
      missing = true
      body = ''
    } else {
      body = selected.join('\n')
    }
  }

  const cut = utf8Beginning(body, OUTPUT_BEGINNING_BYTES)
  let file = null
  if (cut.truncated) {
    fs.mkdirSync(outputDir, { recursive: true })
    file = outputFilePath(outputDir, id)
    fs.writeFileSync(file, markedStreams(stdout, stderr), 'utf8')
  }

  let saved = null
  let saveFailed = false
  const dest = String(ulozitDo ?? '').trim()
  if (dest) {
    try {
      fs.writeFileSync(dest, markedStreams(stdout, stderr), 'utf8')
      saved = dest
    } catch {
      saveFailed = true
    }
  }

  const chunks = []
  if (timedOut) chunks.push(timeoutText(akce, limit))
  else chunks.push(row.finished.replaceAll('{code}', String(code ?? 0)))
  if (parts.length >= 2) chunks.push(output.twoParts)
  if (missing) chunks.push(output.noPart)
  else if (cut.text) chunks.push(cut.text)
  if (cut.truncated && file) chunks.push(output.truncated + file)
  if (saved) chunks.push(output.saved + saved)
  if (saveFailed) chunks.push(output.saveFailed)
  if (timedOut) chunks.push(row.stopped)
  return { text: chunks.join('\n'), file }
}

export function transferBaseName(filePath) {
  const raw = String(filePath ?? '').trim()
  if (!raw) return null
  const base = path.win32.basename(raw.replaceAll('/', path.win32.sep))
  if (!base || base === '.' || base === '..') return null
  return base
}

function isFileInfo(info) {
  if (!info) return false
  if (typeof info.isFile === 'function') return info.isFile()
  return info.isFile === true
}

function isDirInfo(info) {
  if (!info) return false
  if (typeof info.isDirectory === 'function') return info.isDirectory()
  return info.isDirectory === true
}

function filled(value) {
  return String(value ?? '').trim() !== ''
}

function hasTransferCast(body) {
  const cast = body?.cast
  if (Array.isArray(cast)) return cast.length > 0
  if (cast && typeof cast === 'object') return true
  const konec = Number(body?.konec)
  return Number.isInteger(konec) && konec > 0
}

/** Parameter sentences, before a transfer is queued. */
function transferRefusal(akce, body) {
  const row = sentences[akce]
  if (akce === 'stahnout') {
    if (filled(body?.text) || filled(body?.slozka) || body?.strict === true || hasTransferCast(body)) {
      return row.badParam
    }
    if (!filled(body?.cesta)) return row.missingPath
    return null
  }
  if (filled(body?.text) || filled(body?.ulozitDo) || hasTransferCast(body)) return row.badParam
  if (!filled(body?.cesta)) return row.missingPath
  if (!filled(body?.slozka)) return row.missingFolderParam
  return null
}

function kindSentence(akce, name) {
  const ext = path.extname(String(name || '')).toLowerCase()
  const row = sentences[akce]
  const text = row.blockedKind.replaceAll('{ext}', ext)
  if (ext === '.apk') return `${text}\n${row.apkInstall}`
  return text
}

/** A file on the computer, or the sentence that refuses it before the phone sees it. */
export function uploadSource(body, files = fs) {
  const row = sentences.nahrat
  const cesta = String(body?.cesta ?? '').trim()
  const name = transferBaseName(cesta)
  if (!cesta) return { error: row.missingPath }
  if (!name) return { error: row.missingOnComputer }
  let info
  try {
    info = files.statSync(cesta)
  } catch (err) {
    if (err && err.code === 'ENOENT') return { error: row.missingOnComputer }
    throw err
  }
  if (isDirInfo(info)) return { error: row.isFolder }
  if (!isFileInfo(info)) return { error: row.missingOnComputer }
  if (isBlockedExt(cesta)) return { error: kindSentence('nahrat', cesta) }
  if (Number(info.size) > RAW_MAX_BYTES) return { error: row.tooBig }
  return { path: path.resolve(cesta), name, size: Number(info.size) }
}

/** Parameter sentences for an install, before aapt or the phone. */
export function installRefusal(body) {
  const row = sentences.instalace
  if (filled(body?.text) || filled(body?.slozka) || filled(body?.ulozitDo) || body?.strict === true || hasTransferCast(body)) {
    return row.badParam
  }
  if (!filled(body?.cesta)) return row.missingPath
  return null
}

function installFile(body, files) {
  const row = sentences.instalace
  const cesta = String(body?.cesta ?? '').trim()
  if (!cesta) return { error: row.missingPath }
  let info
  try {
    info = files.statSync(cesta)
  } catch (err) {
    if (err && err.code === 'ENOENT') return { error: row.missingFile }
    throw err
  }
  if (isDirInfo(info)) return { error: row.isFolder }
  if (!isFileInfo(info)) return { error: row.missingFile }
  return { path: path.resolve(cesta), size: Number(info.size) }
}

/** applicationId from `aapt dump badging`. Empty when the dump has no package name. */
export function packageFromBadging(text) {
  const match = /package:\s+name='([^']+)'/.exec(String(text ?? ''))
  return match ? match[1] : ''
}

function compareToolVersions(left, right) {
  const a = String(left).split('.').map((part) => Number(part) || 0)
  const b = String(right).split('.').map((part) => Number(part) || 0)
  const count = Math.max(a.length, b.length)
  for (let i = 0; i < count; i += 1) {
    const diff = (a[i] || 0) - (b[i] || 0)
    if (diff) return diff
  }
  return 0
}

function unescapeSdkDir(value) {
  return String(value ?? '').trim().replace(/\\\\/g, '\\').replace(/\\:/g, ':')
}

export function sdkDirFromProperties(text) {
  const line = String(text ?? '').split(/\r?\n/).find((row) => row.startsWith('sdk.dir='))
  if (!line) return ''
  return unescapeSdkDir(line.slice('sdk.dir='.length))
}

/** Highest build-tools directory that contains aapt.exe. Empty when the SDK has none. */
export function resolveAapt(sdkDir, fsImpl = fs) {
  if (!sdkDir) return ''
  const tools = path.join(sdkDir, 'build-tools')
  let names
  try {
    names = fsImpl.readdirSync(tools)
  } catch {
    return ''
  }
  const found = names.filter((name) => {
    try {
      return fsImpl.existsSync(path.join(tools, name, 'aapt.exe'))
    } catch {
      return false
    }
  }).sort(compareToolVersions)
  if (!found.length) return ''
  return path.join(tools, found[found.length - 1], 'aapt.exe')
}

function readSdkDir(fsImpl) {
  const file = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'local.properties')
  try {
    return sdkDirFromProperties(fsImpl.readFileSync(file, 'utf8'))
  } catch {
    return ''
  }
}

export function defaultRunAapt(file, deps = {}) {
  const fsImpl = deps.files || fs
  const bin = deps.aaptPath ?? resolveAapt(deps.sdkDir ?? readSdkDir(fsImpl), fsImpl)
  if (!bin) return { started: false, stdout: '' }
  const spawn = deps.spawn || spawnSync
  const result = spawn(bin, ['dump', 'badging', file], { encoding: 'utf8' })
  if (result?.error) return { started: false, stdout: '' }
  return { started: true, stdout: String(result.stdout ?? '') }
}

/**
 * A package file the phone may install, or the sentence that refuses it first.
 * A protected applicationId never leaves the computer. A missing aapt does not call pm.
 * A dump with no package name still goes to the phone, and pm's own text is the answer.
 */
export function prepareInstall(body, { files = fs, runAapt = defaultRunAapt } = {}) {
  const refused = installRefusal(body)
  if (refused) return { error: refused }
  const source = installFile(body, files)
  if (source.error) return source
  const dumped = runAapt(source.path) || { started: false, stdout: '' }
  if (dumped.started === false) return { error: sentences.instalace.unreadable }
  const packageId = packageFromBadging(dumped.stdout)
  if (packageId === GROK_PACKAGE) return { error: sentences.prikaz.lockGrokInstall }
  if (packageId === SHIZUKU_PACKAGE) return { error: sentences.prikaz.lockShizukuInstall }
  return { path: source.path, packageId, size: source.size }
}

function installPhoneText(stderr, stdout, id, outputDir) {
  const row = sentences.instalace
  const err = String(stderr ?? '')
  const out = String(stdout ?? '')
  const phone = err.trim() !== '' ? err : out
  if (phone.trim() === '') return `${row.rejected}\n${row.rejectedNext}`
  const cut = utf8Beginning(phone, OUTPUT_BEGINNING_BYTES)
  let file = null
  if (cut.truncated) {
    try {
      fs.mkdirSync(outputDir, { recursive: true })
      file = outputFilePath(outputDir, id)
      fs.writeFileSync(file, markedStreams(out, err), 'utf8')
    } catch {
      file = null
    }
  }
  const chunks = [row.rejected]
  if (cut.text) chunks.push(cut.text)
  if (cut.truncated && file) chunks.push(sentences.prikaz.truncated + file)
  chunks.push(row.rejectedNext)
  return chunks.join('\n')
}

/** The install reply. The phone sends flags. The sentences stay here. */
export function installReply({
  timedOut = false,
  binderUp = true,
  exitCode = -1,
  stderr = '',
  stdout = '',
  pathOk = false,
  foregroundName = '',
  foregroundPkg = '',
  packageId = '',
  otevrit = false,
  limitSeconds,
  id = '',
  outputDir,
} = {}) {
  const row = sentences.instalace
  const limit = limitSeconds ?? row.limitSeconds
  if (timedOut) return timeoutText('instalace', limit)
  if (binderUp === false) return row.noShizuku
  const idText = String(packageId || '').trim()
  const name = String(foregroundName || '').trim()
  const front = String(foregroundPkg || '').trim()
  const installed = Number(exitCode) === 0 && pathOk === true && idText !== ''
  if (installed) {
    const lines = [row.installed, idText]
    if (otevrit) {
      if (front === idText && name !== '' && name !== idText) {
        lines.push(row.opened.replaceAll('{name}', name).replaceAll('{package}', front))
      } else {
        lines.push(row.openFailed)
      }
    }
    return lines.join('\n')
  }
  return installPhoneText(stderr, stdout, id, outputDir)
}

/**
 * Where a download is written.
 * A named file is that path. An existing directory keeps a free name inside it.
 * A missing parent is not created.
 */
function downloadPlacement(body, baseName, files) {
  const dest = String(body?.ulozitDo ?? '').trim()
  if (!dest) return { dir: null, baseName, mode: 'free' }
  let info
  try {
    info = files.statSync(dest)
  } catch (err) {
    if (!err || err.code !== 'ENOENT') throw err
    const parent = path.dirname(dest)
    let parentInfo
    try {
      parentInfo = files.statSync(parent)
    } catch (parentErr) {
      if (parentErr && parentErr.code === 'ENOENT') return { error: sentences.stahnout.cannotSave }
      throw parentErr
    }
    if (!isDirInfo(parentInfo)) return { error: sentences.stahnout.cannotSave }
    return { dir: parent, baseName: path.basename(dest), mode: 'exact' }
  }
  if (isDirInfo(info)) return { dir: dest, baseName, mode: 'free' }
  if (isFileInfo(info)) {
    return { dir: path.dirname(dest), baseName: path.basename(dest), mode: 'overwrite' }
  }
  return { error: sentences.stahnout.cannotSave }
}

/** Extension and size, before a download is written or an upload is read. */
export function prepareByteWrite(name, length) {
  if (isBlockedExt(String(name || ''))) return { ok: false, status: 415, error: 'blocked' }
  if (Number(length) > RAW_MAX_BYTES) return { ok: false, status: 413, error: 'too big' }
  return { ok: true }
}

export function prepareByteRead(filePath, files = fs) {
  if (isBlockedExt(String(filePath || ''))) return { ok: false, status: 415, error: 'blocked' }
  let info
  try {
    info = files.statSync(filePath)
  } catch (err) {
    if (err && err.code === 'ENOENT') return { ok: false, status: 404, error: 'missing' }
    throw err
  }
  if (!isFileInfo(info)) return { ok: false, status: 400, error: 'not a file' }
  if (Number(info.size) > RAW_MAX_BYTES) return { ok: false, status: 413, error: 'too big' }
  return { ok: true, size: Number(info.size) }
}

const DOWNLOAD_NAME_CAP = 999

function downloadAlias(baseName, n) {
  if (n <= 1) return baseName
  const ext = path.extname(baseName)
  const stem = ext ? baseName.slice(0, -ext.length) : baseName
  return `${stem}-${n}${ext}`
}

function downloadPart(dir, baseName) {
  return path.join(dir, `${baseName}.part`)
}

function clearPartial(dir, baseName) {
  if (!dir || !baseName) return
  fs.rmSync(downloadPart(dir, baseName), { force: true })
}

function renamePart(part, dest) {
  try {
    fs.renameSync(part, dest)
    return true
  } catch {
    return false
  }
}

/**
 * The part is renamed only after its length matches.
 * A free name is chosen here. An existing foreign file is left in place.
 * An exact path replaces a file only when that file is already there.
 */
function commitDownload(dir, baseName, signedLength, mode) {
  if (!dir || !baseName) return null
  const part = downloadPart(dir, baseName)
  if (!fs.existsSync(part)) return null
  const size = fs.statSync(part).size
  if (size !== signedLength) {
    fs.rmSync(part, { force: true })
    return { failed: 'length' }
  }
  if (mode === 'overwrite' || mode === 'exact') {
    const dest = path.join(dir, baseName)
    let replaced = false
    if (fs.existsSync(dest)) {
      if (!isFileInfo(fs.statSync(dest))) {
        fs.rmSync(part, { force: true })
        return { failed: 'save' }
      }
      replaced = true
      fs.rmSync(dest, { force: true })
    }
    if (!renamePart(part, dest)) {
      fs.rmSync(part, { force: true })
      return { failed: 'save' }
    }
    return { path: path.resolve(dest), replaced }
  }
  for (let n = 1; n <= DOWNLOAD_NAME_CAP; n += 1) {
    const dest = path.join(dir, downloadAlias(baseName, n))
    if (fs.existsSync(dest)) continue
    if (!renamePart(part, dest)) {
      if (fs.existsSync(dest)) continue
      fs.rmSync(part, { force: true })
      return { failed: 'save' }
    }
    return { path: path.resolve(dest), replaced: false }
  }
  fs.rmSync(part, { force: true })
  return { failed: 'save' }
}

function phoneJoin(folder, name) {
  const base = String(folder || '').replace(/\/+$/, '')
  if (!base || !name) return ''
  return `${base}/${name}`
}

/**
 * The file reply the agent reads.
 * A download is renamed into place only after the byte length matches.
 * A limit or a failure removes the part. A foreign file of the same name stays.
 */
export function prenosReply({
  akce,
  timedOut = false,
  binderUp = true,
  missing = false,
  missingFolder = false,
  isFolder = false,
  tooBig = false,
  blocked = false,
  replaced = false,
  ok = false,
  remotePath = '',
  limitSeconds,
  outputDir,
  baseName,
  kindName = '',
  saveMode = 'free',
  signedLength = -1,
  folder = '',
} = {}) {
  const row = sentences[akce] || sentences.stahnout
  const limit = limitSeconds ?? row.limitSeconds
  const clear = () => clearPartial(outputDir, baseName)
  if (timedOut) {
    clear()
    return { text: timeoutText(akce, limit) }
  }
  if (binderUp === false) {
    clear()
    return { text: row.noShizuku }
  }
  if (tooBig) {
    clear()
    return { text: row.tooBig }
  }
  if (blocked) {
    clear()
    return { text: kindSentence(akce, kindName || baseName) }
  }
  if (akce === 'nahrat') {
    clear()
    if (isFolder) return { text: row.isFolder }
    if (missingFolder) return { text: row.missingFolder }
    if (missing) return { text: row.missingOnComputer }
    if (ok) {
      const where = String(remotePath || '').trim() || phoneJoin(folder, baseName)
      const lines = [row.onPhone]
      if (where) lines.push(where)
      if (replaced) lines.push(row.replaced)
      return { text: lines.join('\n') }
    }
    return { text: row.missingFolder }
  }
  if (isFolder) {
    clear()
    return { text: row.isFolder }
  }
  if (missing) {
    clear()
    return { text: row.missingOnPhone }
  }
  if (ok) {
    const saved = commitDownload(outputDir, baseName, signedLength, saveMode)
    if (saved?.path) {
      const lines = [row.downloaded, saved.path]
      if (saved.replaced) lines.push(row.replacedOnComputer)
      return { text: lines.join('\n') }
    }
    clear()
    if (saved?.failed === 'save') return { text: row.cannotSave }
    return { text: row.missingOnPhone }
  }
  clear()
  return { text: row.missingOnPhone }
}

function ovladaniFilled(body, key) {
  return String(body?.[key] ?? '').trim() !== ''
}

function ovladaniForbidden(body, keys) {
  for (const key of keys) {
    if (key === 'otevrit' || key === 'strict' || key === 'celyStrom') {
      if (body?.[key] === true) return true
      continue
    }
    if (key === 'konec') {
      const n = Number(body?.konec)
      if (Number.isInteger(n) && n > 0) return true
      continue
    }
    if (key === 'cast') {
      if (declaredParts(body?.cast).length > 0) return true
      continue
    }
    if (ovladaniFilled(body, key)) return true
  }
  return false
}

/** A parameter the action does not take, or a value that never reaches the phone. */
export function ovladaniRefusal(body) {
  const akce = deviceAction(body)
  if (!isOvladani(akce)) return null
  const row = sentences[akce]
  if (ovladaniForbidden(body, OVLADANI_FORBIDDEN[akce])) return row.badParam
  if (akce === 'prvky' && declaredParts(body?.cast).length >= 2) return sentences.prikaz.twoParts
  if (akce === 'klepnout') {
    const ways = ['text', 'id', 'poradi', 'misto'].filter((key) => ovladaniFilled(body, key))
    if (ways.length === 0) return row.needsOne
    if (ways.length > 1) return row.oneWay
  }
  if (akce === 'psat' && !ovladaniFilled(body, 'text')) return sentences.ovladani.emptyText
  if (akce === 'klavesa') {
    if (!ovladaniFilled(body, 'klavesa')) return row.badParam
    if (!knownKey(body.klavesa)) return sentences.ovladani.unknownKey
  }
  if (akce === 'gesto') {
    if (!ovladaniFilled(body, 'gesto')) return row.badParam
    const name = knownGesture(body.gesto)
    if (!name) return sentences.ovladani.unknownGesture
    if (name === 'misto' && (!ovladaniFilled(body, 'misto') || !ovladaniFilled(body, 'cil'))) {
      return sentences.ovladani.needsEnds
    }
  }
  if (akce === 'cekat' && !ovladaniFilled(body, 'text')) return row.needsText
  return null
}

function frontLine(name, pkg) {
  return sentences.ovladani.front
    .replaceAll('{name}', String(name ?? ''))
    .replaceAll('{package}', String(pkg ?? ''))
}

function withFront(head, name, pkg, shade) {
  const lines = [head]
  if (shade) lines.push(sentences.ovladani.shadeLine)
  else if (name && pkg) lines.push(frontLine(name, pkg))
  return lines.join('\n')
}

function shapeListing(lines, cast, ulozitDo, id, outputDir) {
  const parts = declaredParts(cast)
  const all = (Array.isArray(lines) ? lines : []).map((line) => String(line))
  const whole = all.join('\n')
  if (parts.length >= 2) return sentences.prikaz.twoParts
  let body = whole
  let missing = false
  if (parts.length === 1) {
    const selected = selectPart(all, parts[0])
    if (selected == null) {
      missing = true
      body = ''
    } else {
      body = selected.join('\n')
    }
  }
  const cut = utf8Beginning(body, OUTPUT_BEGINNING_BYTES)
  let file = null
  if (cut.truncated) {
    try {
      fs.mkdirSync(outputDir, { recursive: true })
      file = outputFilePath(outputDir, id)
      fs.writeFileSync(file, whole, 'utf8')
    } catch {
      file = null
    }
  }
  let saved = null
  let saveFailed = false
  const dest = String(ulozitDo ?? '').trim()
  if (dest) {
    try {
      fs.writeFileSync(dest, whole, 'utf8')
      saved = dest
    } catch {
      saveFailed = true
    }
  }
  const chunks = []
  if (missing) chunks.push(sentences.prikaz.noPart)
  else if (cut.text) chunks.push(cut.text)
  if (cut.truncated && file) chunks.push(sentences.prikaz.truncated + file)
  if (saved) chunks.push(sentences.prikaz.saved + saved)
  if (saveFailed) chunks.push(sentences.prikaz.saveFailed)
  return chunks.join('\n')
}

/**
 * The screen-control reply. The phone sends flags and rows. The sentences stay here.
 * A time limit is only the time sentence: it does not claim the action happened.
 */
export function ovladaniReply({
  akce = 'prvky',
  timedOut = false,
  binderUp = true,
  locked = false,
  shade = false,
  wrongApp = false,
  xmlRead = true,
  reason = '',
  lines = [],
  fieldText = '',
  unchanged = false,
  name = '',
  pkg = '',
  limitSeconds,
  cast = null,
  ulozitDo = '',
  id = '1',
  outputDir = commandOutputDir(),
} = {}) {
  const row = sentences[akce] || sentences.prvky
  const limit = limitSeconds ?? row.limitSeconds
  const words = sentences.ovladani
  if (timedOut) return timeoutText(akce, limit)
  if (binderUp === false) return row.noShizuku
  if (locked) return words.locked
  if (reason === 'shade') return words.shade
  if (wrongApp || reason === 'wrongApp') {
    return [words.wrongApp, `${name} (${pkg})`, words.wrongAppNext].join('\n')
  }
  if (reason === 'badPlace') return words.badPlace
  if (reason === 'offscreen') return words.offscreen
  if (xmlRead === false) return words.controlOff
  if (reason === 'empty') {
    return words.empty.replaceAll('{name}', String(name ?? '')).replaceAll('{package}', String(pkg ?? ''))
  }
  if (reason === 'ambiguous') {
    const rows = (Array.isArray(lines) ? lines : []).map(String).filter((line) => line !== '')
    return [words.ambiguous, ...rows].join('\n')
  }
  if (reason === 'shadeClosed') return words.shadeClosed
  if (reason === 'missing') {
    const lines = [words.missing]
    if (name && pkg) lines.push(frontLine(name, pkg))
    return lines.join('\n')
  }
  if (reason === 'partial') return words.partial.replaceAll('{text}', String(fieldText ?? ''))
  if (reason === 'nowhere') return words.nowhere
  if (reason === 'occupied') return words.occupied.replaceAll('{text}', String(fieldText ?? ''))
  if (reason === 'mismatch') return words.notWritten
  if (reason === 'fragment') return words.fragment.replaceAll('{text}', String(fieldText ?? ''))
  if (reason === 'absent') return row.timeout.replaceAll('{limit}', formatLimit(limit))
  if (reason === 'found') return words.waiting
  if (reason === 'tap') {
    const head = unchanged ? `${words.tapped}\n${words.unchanged}` : words.tapped
    return withFront(head, name, pkg, shade)
  }
  if (reason === 'typed') {
    const now = words.fieldNow.replaceAll('{text}', String(fieldText ?? ''))
    return withFront(`${words.written}\n${now}`, name, pkg, shade)
  }
  if (reason === 'key') return withFront(words.key, name, pkg, shade)
  if (reason === 'gesture') return withFront(words.gesture, name, pkg, shade)
  const body = shapeListing(lines, cast, ulozitDo, id, outputDir)
  if (shade) return body ? `${body}\n${words.shadeLine}` : words.shadeLine
  return body
}

function ovladaniPayload(job) {
  const body = job.body || {}
  const payload = {
    type: 'device',
    id: job.id,
    akce: job.akce,
    casSekund: job.limitSeconds,
    text: String(body.text ?? ''),
    prvekId: String(body.id ?? ''),
    poradi: String(body.poradi ?? ''),
    misto: String(body.misto ?? ''),
    cil: String(body.cil ?? ''),
    pole: String(body.pole ?? ''),
    klavesa: knownKey(body.klavesa) || '',
    gesto: knownGesture(body.gesto) || '',
    celyStrom: body.celyStrom === true,
    jenVAplikaci: String(body.jenVAplikaci ?? ''),
    vcetneOznamovaciListy: body.vcetneOznamovaciListy === true,
    nahradit: body.nahradit === true,
  }
  const wait = positiveWhole(body.zkouskaCekatSekund)
  if (wait != null) payload.zkouskaCekatSekund = wait
  return payload
}

function phoneSentences(akce) {
  if (akce === 'prikaz' || akce === 'skript') {
    const row = sentences[akce]
    const locks = sentences.prikaz
    return {
      empty: row.empty,
      noShizuku: row.noShizuku,
      finished: row.finished,
      timeout: row.timeout,
      stopped: row.stopped,
      lockGrokInstall: locks.lockGrokInstall,
      lockShizukuInstall: locks.lockShizukuInstall,
      lockUninstall: locks.lockUninstall,
    }
  }
  return {
    noShizuku: sentences.stav.noShizuku,
    controlOff: sentences.stav.controlOff,
    controlOn: sentences.stav.controlOn,
    timeout: sentences.stav.timeout,
    locked: sentences.stav.locked,
  }
}

function positiveWhole(value) {
  const n = Number(value)
  if (!Number.isInteger(n) || n <= 0) return null
  return n
}

export function phonePayload(job) {
  if (job.akce === 'stahnout' || job.akce === 'nahrat') {
    const payload = {
      type: 'device',
      id: job.id,
      akce: job.akce,
      casSekund: job.limitSeconds,
      maxBytes: RAW_MAX_BYTES,
      blockedExt: [...BLOCKED_EXT],
    }
    if (job.akce === 'stahnout') payload.cesta = String(job.body?.cesta ?? '')
    if (job.akce === 'nahrat') {
      payload.slozka = String(job.body?.slozka ?? '')
      payload.jmeno = String(job.baseName || '')
    }
    const wait = positiveWhole(job.body?.zkouskaCekatSekund)
    if (wait != null) payload.zkouskaCekatSekund = wait
    return payload
  }
  if (job.akce === 'instalace') {
    const payload = {
      type: 'device',
      id: job.id,
      akce: job.akce,
      casSekund: job.limitSeconds,
      otevrit: job.body?.otevrit === true,
      packageId: String(job.packageId || ''),
      velikost: Number(job.velikost) || 0,
      jmeno: `grokbuild-phone-agent-${job.id}.apk`,
    }
    const wait = positiveWhole(job.body?.zkouskaCekatSekund)
    if (wait != null) payload.zkouskaCekatSekund = wait
    return payload
  }
  if (isOvladani(job.akce)) return ovladaniPayload(job)
  if (job.akce === 'snimek') {
    const payload = {
      type: 'device',
      id: job.id,
      akce: job.akce,
      casSekund: job.limitSeconds,
    }
    const wait = positiveWhole(job.body?.zkouskaCekatSekund)
    if (wait != null) payload.zkouskaCekatSekund = wait
    return payload
  }
  const payload = {
    type: 'device',
    id: job.id,
    akce: job.akce,
    casSekund: job.limitSeconds,
    limitLabel: formatLimit(job.limitSeconds),
    sentences: phoneSentences(job.akce),
  }
  if (job.akce === 'prikaz') payload.text = String(job.commandText ?? '')
  if (job.akce === 'skript') payload.text = String(job.scriptText ?? '')
  if (job.akce === 'skript' && job.body?.strict === true) payload.strict = true
  return payload
}

function shapePhoneResult(job, msg) {
  if (job.akce === 'stahnout' || job.akce === 'nahrat') {
    const signed = Number(msg?.length)
    return prenosReply({
      akce: job.akce,
      timedOut: msg?.timedOut === true,
      binderUp: msg?.binderUp !== false,
      missing: msg?.missing === true,
      missingFolder: msg?.missingFolder === true,
      isFolder: msg?.isFolder === true,
      tooBig: msg?.tooBig === true,
      blocked: msg?.blocked === true,
      replaced: msg?.replaced === true,
      ok: msg?.ok === true,
      remotePath: String(msg?.remotePath ?? ''),
      limitSeconds: job.limitSeconds,
      outputDir: job.saveDir || job.outputDir,
      baseName: job.saveBase || job.baseName,
      kindName: job.baseName,
      saveMode: job.saveMode || 'free',
      signedLength: Number.isInteger(signed) ? signed : -1,
      folder: job.folder,
    }).text
  }
  if (job.akce === 'instalace') {
    return installReply({
      timedOut: msg?.timedOut === true,
      binderUp: msg?.binderUp !== false,
      exitCode: msg?.exitCode,
      stderr: msg?.stderr ?? '',
      stdout: msg?.stdout ?? '',
      pathOk: msg?.pathOk === true,
      foregroundName: msg?.foregroundName ?? '',
      foregroundPkg: msg?.foregroundPkg ?? '',
      packageId: job.packageId,
      otevrit: job.body?.otevrit === true,
      limitSeconds: job.limitSeconds,
      id: job.id,
      outputDir: job.outputDir,
    })
  }
  if (isOvladani(job.akce)) {
    return ovladaniReply({
      akce: job.akce,
      timedOut: msg?.timedOut === true,
      binderUp: msg?.binderUp !== false,
      locked: msg?.locked === true,
      shade: msg?.shade === true,
      wrongApp: msg?.wrongApp === true,
      xmlRead: msg?.xmlRead !== false,
      reason: String(msg?.reason ?? ''),
      lines: Array.isArray(msg?.lines) ? msg.lines : [],
      fieldText: String(msg?.poleText ?? ''),
      unchanged: msg?.unchanged === true,
      name: String(msg?.name ?? ''),
      pkg: String(msg?.pkg ?? ''),
      limitSeconds: job.limitSeconds,
      cast: job.body?.cast,
      ulozitDo: job.body?.ulozitDo,
      id: job.id,
      outputDir: job.outputDir,
    })
  }
  if (job.akce === 'snimek') {
    return snimekReply({
      timedOut: msg?.timedOut === true,
      binderUp: msg?.binderUp !== false,
      ok: msg?.ok === true,
      pngBase64: msg?.png,
      stderr: msg?.stderr ?? '',
      limitSeconds: job.limitSeconds,
      id: job.id,
      outputDir: job.outputDir,
    }).text
  }
  if (job.akce !== 'prikaz' && job.akce !== 'skript') return String(msg?.text ?? '')
  const row = sentences[job.akce]
  if (msg?.binderUp === false) return row.noShizuku
  if (msg?.locked) return lockText(msg.locked)
  if (msg?.ran === false && msg?.text) return String(msg.text)
  if (msg?.timedOut === true || msg?.code != null || msg?.stdout != null || msg?.stderr != null) {
    return commandReply({
      akce: job.akce,
      code: msg.code,
      stdout: msg.stdout ?? '',
      stderr: msg.stderr ?? '',
      timedOut: msg.timedOut === true,
      limitSeconds: job.limitSeconds,
      cast: job.body?.cast,
      ulozitDo: job.body?.ulozitDo,
      ordered: msg.ordered,
      id: job.id,
    }).text
  }
  return String(msg?.text ?? '')
}

/**
 * @param {object} options
 * @param {(payload: object) => boolean} options.send true when a phone socket accepted the payload
 * @param {(fn: () => void, ms: number) => unknown} [options.schedule]
 * @param {(handle: unknown) => void} [options.clear]
 */
export function createDeviceQueue({
  send,
  schedule = (fn, ms) => setTimeout(fn, ms),
  clear = (handle) => {
    if (handle != null) clearTimeout(handle)
  },
  outputDir = commandOutputDir(),
  files = fs,
  runAapt = defaultRunAapt,
} = {}) {
  let seq = 0
  const waiting = []
  let current = null

  function arm(job) {
    if (job.timer != null) clear(job.timer)
    const ms = (job.limitSeconds + DEVICE_GRACE_SECONDS) * 1000
    job.timer = schedule(() => {
      clearPartial(job.saveDir || job.outputDir, job.saveBase || job.baseName)
      job.partialDest = false
      finish(job, timeoutText(job.akce, job.limitSeconds))
    }, ms)
  }

  function finish(job, text) {
    if (job.settled) return
    job.settled = true
    if (job.timer != null) clear(job.timer)
    job.timer = null
    if (current === job) current = null
    job.resolve({ text: String(text ?? '') })
    pump()
  }

  function pump() {
    if (current || !waiting.length) return
    const job = waiting.shift()
    current = job
    const accepted = send(phonePayload(job)) === true
    if (!accepted) {
      current = null
      finish(job, noPhoneText(job.akce))
      return
    }
    job.delivered = true
    arm(job)
  }

  return {
    request(body) {
      const akce = deviceAction(body)
      if (!akce) return Promise.resolve({ text: '', accepted: false })
      // Stav waits behind a screenshot. The busy sentence stays on a command or a script.
      if (akce === 'stav' && current && !current.settled && (current.akce === 'prikaz' || current.akce === 'skript')) {
        return Promise.resolve({ text: stavBusyText() })
      }
      let commandText = null
      if (akce === 'prikaz') {
        const source = commandSource(body)
        if (source.error) return Promise.resolve({ text: source.error })
        const lock = commandLock(source.text)
        if (lock) return Promise.resolve({ text: lockText(lock) })
        commandText = source.text
      }
      let scriptText = null
      if (akce === 'skript') {
        const source = scriptSource(body)
        if (source.error) return Promise.resolve({ text: source.error })
        const lock = commandLock(source.text)
        if (lock) return Promise.resolve({ text: lockText(lock) })
        scriptText = source.text
      }
      if (akce === 'stahnout' || akce === 'nahrat') {
        const refused = transferRefusal(akce, body)
        if (refused) return Promise.resolve({ text: refused })
      }
      if (isOvladani(akce)) {
        const refused = ovladaniRefusal(body)
        if (refused) return Promise.resolve({ text: refused })
      }
      let packageId = ''
      let velikost = 0
      let baseName = null
      let filePath = ''
      let saveDir = null
      let saveBase = null
      let saveMode = 'free'
      if (akce === 'instalace') {
        const prepared = prepareInstall(body, { files, runAapt })
        if (prepared.error) return Promise.resolve({ text: prepared.error })
        packageId = prepared.packageId
        velikost = prepared.size
        filePath = prepared.path
      }
      if (akce === 'nahrat') {
        const source = uploadSource(body, files)
        if (source.error) return Promise.resolve({ text: source.error })
        baseName = source.name
        filePath = source.path
      }
      if (akce === 'stahnout') {
        baseName = transferBaseName(body?.cesta)
        if (!baseName) return Promise.resolve({ text: sentences.stahnout.missingOnPhone })
        const placement = downloadPlacement(body, baseName, files)
        if (placement.error) return Promise.resolve({ text: placement.error })
        saveDir = placement.dir
        saveBase = placement.baseName
        saveMode = placement.mode
      }
      const limitSeconds = limitSecondsFor(akce, body?.casSekund)
      const id = String(++seq)
      return new Promise((resolve) => {
        waiting.push({
          id,
          akce,
          body,
          scriptText,
          limitSeconds,
          commandText,
          outputDir,
          baseName,
          filePath,
          packageId,
          velikost,
          saveDir,
          saveBase,
          saveMode,
          folder: String(body?.slozka ?? ''),
          partialDest: false,
          resolve,
          timer: null,
          settled: false,
          delivered: false,
          started: false,
        })
        pump()
      })
    },
    downloadTarget(id) {
      const job = current
      if (!job || job.settled || job.akce !== 'stahnout' || String(job.id) !== String(id)) {
        return { ok: false, status: 404, error: 'not running' }
      }
      return { ok: true, name: job.baseName }
    },
    uploadPath(id) {
      const job = current
      if (!job || job.settled || String(job.id) !== String(id)) {
        return { ok: false, status: 404, error: 'not running' }
      }
      if (job.akce !== 'nahrat' && job.akce !== 'instalace') {
        return { ok: false, status: 404, error: 'not running' }
      }
      return { ok: true, path: job.filePath, akce: job.akce }
    },
    writeDownload(id, buffer) {
      const job = current
      if (!job || job.settled || job.akce !== 'stahnout' || String(job.id) !== String(id)) {
        return { ok: false, status: 404, error: 'not running' }
      }
      const bytes = Buffer.isBuffer(buffer) ? buffer : Buffer.from(buffer || [])
      const gate = prepareByteWrite(job.baseName, bytes.length)
      if (!gate.ok) return gate
      const dir = job.saveDir || job.outputDir
      const base = job.saveBase || job.baseName
      if (!job.saveDir) fs.mkdirSync(dir, { recursive: true })
      fs.writeFileSync(downloadPart(dir, base), bytes)
      job.partialDest = true
      return { ok: true, bytes: bytes.length }
    },
    acceptsPhone(msg) {
      return msg?.type === 'device_started' || msg?.type === 'device_result'
    },
    onPhone(msg) {
      if (!current || current.settled || String(msg?.id || '') !== current.id) return false
      if (msg.type === 'device_started') {
        current.started = true
        arm(current)
        return true
      }
      if (msg.type === 'device_result') {
        finish(current, shapePhoneResult(current, msg))
        return true
      }
      return false
    },
  }
}
