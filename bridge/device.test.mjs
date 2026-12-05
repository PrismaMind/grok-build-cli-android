import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {
  DEVICE_GRACE_SECONDS,
  OUTPUT_BEGINNING_BYTES,
  commandLock,
  commandOutputDir,
  commandReply,
  commandSource,
  createDeviceQueue,
  deviceAction,
  deviceSentences,
  emptyCommandText,
  formatLimit,
  lockText,
  noPhoneText,
  phonePayload,
  prepareByteRead,
  prepareByteWrite,
  prikazLimitSeconds,
  stavBusyText,
  stavLimitSeconds,
  stavText,
  timeoutText,
  installReply,
  installRefusal,
  packageFromBadging,
  prepareInstall,
  resolveAapt,
  sdkDirFromProperties,
  uploadSource,
  isOvladani,
  knownGesture,
  knownKey,
  ovladaniRefusal,
  ovladaniReply,
} from './device.mjs'
import { BLOCKED_EXT, RAW_MAX_BYTES, isBlockedExt } from './files.mjs'

const S = deviceSentences()

function manualClock() {
  let now = 0
  let seq = 0
  const timers = new Map()
  return {
    schedule(fn, ms) {
      const id = ++seq
      timers.set(id, { fn, at: now + ms, ms, cleared: false, fired: false })
      return id
    },
    clear(id) {
      const timer = timers.get(id)
      if (timer) timer.cleared = true
    },
    advance(ms) {
      now += ms
      const due = [...timers.values()]
        .filter((timer) => !timer.cleared && !timer.fired && timer.at <= now)
        .sort((a, b) => a.at - b.at)
      for (const timer of due) {
        if (timer.cleared || timer.fired) continue
        timer.fired = true
        timer.fn()
      }
    },
    pending() {
      return [...timers.values()].filter((timer) => !timer.cleared && !timer.fired)
    },
  }
}

function queue(send, clock = manualClock(), outputDir, files) {
  const sent = []
  const options = {
    send(payload) {
      sent.push(payload)
      return send(payload)
    },
    schedule: clock.schedule,
    clear: clock.clear,
  }
  if (outputDir != null) options.outputDir = outputDir
  if (files != null) options.files = files
  const q = createDeviceQueue(options)
  return { q, sent, clock }
}

function tempDir() {
  return fs.mkdtempSync(path.join(os.tmpdir(), 'snimek-'))
}

const PNG_BYTES = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0xff])
const PNG_B64 = PNG_BYTES.toString('base64')

function pngNames(dir) {
  return fs.readdirSync(dir).filter((name) => name.endsWith('.png') || name.endsWith('.png.part'))
}

test('stav sentences are the product sentences', () => {
  const stored = deviceSentences().stav
  assert.equal(stored.limitSeconds, 15)
  assert.equal(stavLimitSeconds(undefined), 15)
  assert.equal(stavLimitSeconds(null), 15)
  assert.equal(stavLimitSeconds(''), 15)
  assert.equal(stavLimitSeconds(0), 15)
  assert.equal(stavLimitSeconds(45), 45)

  const offline = noPhoneText()
  assert.equal(offline, stored.noPhone)
  assert.equal(offline, 'Phone is not connected. Try again once it is connected.')

  const binder = stavText({ binderUp: false, name: 'Maps', pkg: 'com.google.android.apps.maps' })
  assert.equal(binder, stored.noShizuku)
  assert.equal(binder.includes('Shizuku-Next is not running.'), true)
  assert.equal(/adb|wireless|debug/i.test(binder), false)

  const off = stavText({
    binderUp: true,
    controlOn: false,
    name: 'Maps',
    pkg: 'com.google.android.apps.maps',
  })
  assert.equal(
    off,
    'Phone is connected. Shizuku-Next is running. Screen control is off. Foreground app: Maps (com.google.android.apps.maps). Enable screen control before interacting with the screen.',
  )

  const on = stavText({
    binderUp: true,
    controlOn: true,
    name: 'Maps',
    pkg: 'com.google.android.apps.maps',
  })
  assert.equal(
    on,
    'Phone is connected. Shizuku-Next is running. Screen control is on. Foreground app: Maps (com.google.android.apps.maps).',
  )

  const timeout = timeoutText('stav', 15)
  assert.equal(timeout, 'Status timed out. The limit was 15 seconds. Try again with a longer timeout.')
  assert.equal(stavBusyText(), 'Phone is connected. Another request is still running. Check status again once it finishes.')
  assert.equal(stored.busy, stavBusyText())
  assert.equal(formatLimit(15), '15 seconds')
})

test('a longer stav limit is named in the timeout sentence', () => {
  const longer = timeoutText('stav', 45)
  assert.equal(longer.includes('45 seconds'), true)
  assert.equal(longer.includes('15 seconds'), false)
  assert.equal(longer.startsWith('Status timed out.'), true)
  assert.equal(longer.endsWith('Try again with a longer timeout.'), true)
  assert.equal(formatLimit(60), '1 minute')
  assert.equal(formatLimit(120), '2 minutes')
  assert.equal(formatLimit(300), '5 minutes')
  assert.equal(formatLimit(1), '1 second')
  assert.equal(formatLimit(2), '2 seconds')
  assert.equal(formatLimit(11), '11 seconds')
  assert.equal(formatLimit(21), '21 seconds')
  assert.equal(timeoutText('stav', 60).includes('1 minute'), true)
})

test('a missing phone socket returns the anchor 2 sentence and does not arm a limit', async () => {
  const { q, sent, clock } = queue(() => false)
  const result = await q.request({ akce: 'stav' })
  assert.equal(result.text, S.stav.noPhone)
  assert.equal(sent.length, 1)
  assert.equal(sent[0].akce, 'stav')
  assert.equal(clock.pending().length, 0)
  assert.equal(/adb|wireless|debug/i.test(result.text), false)
})

test('the limit starts when the phone starts, not while the request waits', async () => {
  const { q, sent, clock } = queue(() => true)
  const first = q.request({ akce: 'stav' })
  const second = q.request({ akce: 'stav', casSekund: 45 })
  assert.equal(sent.length, 1)
  assert.equal(sent[0].casSekund, 15)
  assert.equal(clock.pending().length, 1)
  assert.equal(clock.pending()[0].ms, (15 + DEVICE_GRACE_SECONDS) * 1000)

  clock.advance(10_000)
  q.onPhone({ type: 'device_started', id: sent[0].id })
  const pending = clock.pending()
  assert.equal(pending.length, 1)
  assert.equal(pending[0].ms, (15 + DEVICE_GRACE_SECONDS) * 1000)

  clock.advance(19_000)
  q.onPhone({ type: 'device_result', id: sent[0].id, text: 'from-phone' })
  assert.equal((await first).text, 'from-phone')
  assert.equal(sent.length, 2)
  assert.equal(sent[1].casSekund, 45)
  assert.equal(sent[1].limitLabel, '45 seconds')

  clock.advance((45 + DEVICE_GRACE_SECONDS) * 1000 - 1)
  let secondText = ''
  const done = second.then((result) => {
    secondText = result.text
  })
  await Promise.resolve()
  assert.equal(secondText, '')
  clock.advance(1)
  await done
  assert.equal(secondText.includes('45 seconds'), true)
  assert.equal(secondText.includes('15 seconds'), false)
})

test('the phone sentence wins when it answers before the grace', async () => {
  const { q, sent, clock } = queue(() => true)
  const pending = q.request({ akce: 'stav' })
  q.onPhone({ type: 'device_started', id: sent[0].id })
  const reply = stavText({
    binderUp: true,
    controlOn: false,
    name: 'Maps',
    pkg: 'com.google.android.apps.maps',
  })
  q.onPhone({ type: 'device_result', id: sent[0].id, text: reply })
  assert.equal((await pending).text, reply)
  clock.advance(60_000)
  assert.equal((await pending).text, reply)
})

test('stav and prikaz are device actions', () => {
  assert.equal(deviceAction({ akce: 'stav' }), 'stav')
  assert.equal(deviceAction({ akce: 'Stav' }), 'stav')
  assert.equal(deviceAction({ akce: 'prikaz' }), 'prikaz')
  assert.equal(deviceAction({ akce: 'Prikaz' }), 'prikaz')
  assert.equal(deviceAction({ akce: 'skript' }), 'skript')
  assert.equal(deviceAction({ akce: 'Skript' }), 'skript')
  assert.equal(deviceAction({}), null)
})

test('prikaz sentences are the product sentences', () => {
  const stored = deviceSentences().prikaz
  assert.equal(prikazLimitSeconds(undefined), 60)
  assert.equal(prikazLimitSeconds(0), 60)
  assert.equal(prikazLimitSeconds(90), 90)
  assert.equal(emptyCommandText('   '), stored.empty)
  assert.equal(emptyCommandText(''), 'Command is empty. Provide the command text.')
  assert.equal(emptyCommandText('echo a'), null)
  assert.equal(noPhoneText('prikaz'), stored.noPhone)
  assert.equal(stored.noShizuku, 'Command did not run. Shizuku-Next is not running on the phone. Start it and try again.')
  assert.equal(stored.stopped, 'The command is no longer running on the phone.')
  assert.equal(stored.noPart, 'No matching part in output.')
  assert.equal(stored.twoParts, 'Specify only one output filter.')
  assert.equal(stored.saveFailed, 'Cannot save output to that path.')
  assert.equal(stored.truncated, 'Output was truncated. The response shows the beginning. Full output saved to ')
  assert.equal(stored.saved, 'Full output saved to ')
  assert.equal(timeoutText('prikaz', 60), 'Command timed out. The limit was 1 minute. Try again with a longer timeout.')
  assert.equal(formatLimit(60), '1 minute')
  const longer = timeoutText('prikaz', 90)
  assert.equal(longer.includes('90 seconds'), true)
  assert.equal(longer.includes('1 minute'), false)
  assert.equal(longer.startsWith('Command timed out.'), true)
  assert.equal(longer.endsWith('Try again with a longer timeout.'), true)
  assert.equal(/adb|wireless|debug/i.test(stored.noShizuku), false)
})

test('an empty command never reaches the phone', async () => {
  const { q, sent, clock } = queue(() => true)
  const result = await q.request({ akce: 'prikaz', text: '  \n' })
  assert.equal(result.text, S.prikaz.empty)
  assert.equal(sent.length, 0)
  assert.equal(clock.pending().length, 0)
})

test('a missing phone socket returns the command sentence', async () => {
  const { q, sent, clock } = queue(() => false)
  const result = await q.request({ akce: 'prikaz', text: 'echo hi' })
  assert.equal(result.text, S.prikaz.noPhone)
  assert.equal(sent.length, 1)
  assert.equal(clock.pending().length, 0)
  assert.equal(/adb|wireless|debug/i.test(result.text), false)
})

test('a pretended missing binder returns the shizuku sentence and does not describe wireless debugging', async () => {
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'prikaz', text: 'echo hi' })
  q.onPhone({ type: 'device_started', id: sent[0].id })
  q.onPhone({ type: 'device_result', id: sent[0].id, binderUp: false })
  const text = (await pending).text
  assert.equal(text, S.prikaz.noShizuku)
  assert.equal(/adb|wireless|debug/i.test(text), false)
  assert.equal(commandReply({ binderUp: false }).text, text)
})

test('the bridge waits the command limit plus grace and then sends only the time sentence', async () => {
  const { q, sent, clock } = queue(() => true)
  const pending = q.request({ akce: 'prikaz', text: 'echo hi' })
  assert.equal(sent[0].casSekund, 60)
  assert.equal(sent[0].text, 'echo hi')
  assert.equal(clock.pending()[0].ms, (60 + DEVICE_GRACE_SECONDS) * 1000)
  q.onPhone({ type: 'device_started', id: sent[0].id })
  clock.advance((60 + DEVICE_GRACE_SECONDS) * 1000 - 1)
  let text = ''
  const done = pending.then((result) => {
    text = result.text
  })
  await Promise.resolve()
  assert.equal(text, '')
  clock.advance(1)
  await done
  assert.equal(text, timeoutText('prikaz', 60))
  assert.equal(text.includes(S.prikaz.stopped), false)
})

test('a finished command shows the code and both outputs', async () => {
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'prikaz', text: 'echo hi' })
  q.onPhone({ type: 'device_started', id: sent[0].id })
  q.onPhone({
    type: 'device_result',
    id: sent[0].id,
    code: 0,
    stdout: 'hi',
    stderr: 'oops',
    timedOut: false,
    binderUp: true,
    ran: true,
  })
  const text = (await pending).text
  assert.equal(text, 'Command exited with code 0.\nhi\noops')
  assert.equal(text.includes('Command did not run.'), false)

  const failed = commandReply({ code: 3, stdout: 'out', stderr: 'err' })
  assert.equal(failed.text, 'Command exited with code 3.\nout\nerr')
  assert.equal(failed.text.includes('Command did not run.'), false)
  assert.equal(failed.file, null)
})

test('text already read sits under the time sentence', () => {
  const reply = commandReply({
    code: 137,
    stdout: 'partial',
    stderr: 'late',
    timedOut: true,
    limitSeconds: 60,
  })
  assert.equal(
    reply.text,
    `${timeoutText('prikaz', 60)}\npartial\nlate\n${S.prikaz.stopped}`,
  )
  const named = commandReply({
    stdout: 'partial',
    stderr: '',
    timedOut: true,
    limitSeconds: 90,
  })
  assert.equal(named.text.includes('90 seconds'), true)
  assert.equal(named.text.includes('1 minute'), false)
  assert.equal(named.text.includes('partial'), true)
  assert.equal(named.text.endsWith(S.prikaz.stopped), true)
})

test('one part returns that part and two parts return neither', () => {
  const stdout = 'alpha\nbeta\ngamma'
  const last = commandReply({
    code: 0,
    stdout,
    stderr: '',
    cast: [{ druh: 'poslednich', pocet: 1 }],
  })
  assert.equal(last.text, 'Command exited with code 0.\ngamma')
  assert.equal(last.text.includes('alpha'), false)

  const rows = commandReply({
    code: 0,
    stdout,
    stderr: '',
    cast: [{ druh: 'radky', od: 2, do: 3 }],
  })
  assert.equal(rows.text, 'Command exited with code 0.\nbeta\ngamma')

  const missing = commandReply({
    code: 4,
    stdout,
    stderr: '',
    cast: [{ druh: 'obsahuje', text: 'not-here' }],
  })
  assert.equal(
    missing.text,
    `Command exited with code 4.\n${S.prikaz.noPart}`,
  )
  assert.equal(missing.text.includes('alpha'), false)

  const two = commandReply({
    code: 0,
    stdout,
    stderr: '',
    cast: [
      { druh: 'poslednich', pocet: 1 },
      { druh: 'radky', od: 1, do: 1 },
    ],
  })
  assert.equal(two.text.includes(S.prikaz.twoParts), true)
  assert.equal(two.text.includes('alpha'), true)
  assert.equal(two.text.includes('gamma'), true)
  assert.equal(two.text.includes('Command exited with code 0.'), true)
})

test('a long command keeps an 8 KiB beginning and the marked whole file', () => {
  const id = `long-${Date.now()}`
  const tail = 'TAIL-UNIQUE'
  const err = 'ERR-UNIQUE'
  const stdout = `${'A'.repeat(9000)}${tail}`
  const reply = commandReply({ code: 0, stdout, stderr: err, id })
  const sentence = S.prikaz.truncated
  assert.equal(reply.file.startsWith(commandOutputDir()), true)
  assert.equal(reply.text.includes(sentence + reply.file), true)
  assert.equal(reply.text.includes('Command exited with code 0.'), true)
  assert.equal(reply.text.includes(tail), false)
  assert.equal(reply.text.includes(err), false)
  const beginning = reply.text.split('\n')[1]
  assert.equal(Buffer.byteLength(beginning), OUTPUT_BEGINNING_BYTES)
  const stored = fs.readFileSync(reply.file, 'utf8')
  assert.equal(stored.includes('--- stdout ---'), true)
  assert.equal(stored.includes('--- stderr ---'), true)
  assert.equal(stored.includes(tail), true)
  assert.equal(stored.includes(err), true)
  assert.equal(stored.includes(stdout.slice(OUTPUT_BEGINNING_BYTES)), true)
  fs.unlinkSync(reply.file)
})

test('a command that fits does not create a file or the shortening sentence', () => {
  const id = `short-${Date.now()}`
  const reply = commandReply({ code: 0, stdout: 'hello', stderr: '', id })
  assert.equal(reply.file, null)
  assert.equal(reply.text.includes('Output was truncated'), false)
  assert.equal(fs.existsSync(path.join(commandOutputDir(), `${id}.txt`)), false)
})

test('saving the whole output writes that path, and a bad path keeps the result', () => {
  const dir = commandOutputDir()
  fs.mkdirSync(dir, { recursive: true })
  const dest = path.join(dir, `save-${Date.now()}.txt`)
  const saved = commandReply({
    code: 0,
    stdout: 'hello',
    stderr: 'err',
    ulozitDo: dest,
    id: `save-${Date.now()}`,
  })
  const sentence = S.prikaz.saved
  assert.equal(saved.text.includes(sentence + dest), true)
  assert.equal(saved.text.includes('hello'), true)
  assert.equal(saved.text.includes('Output was truncated'), false)
  const body = fs.readFileSync(dest, 'utf8')
  assert.equal(body.includes('--- stdout ---'), true)
  assert.equal(body.includes('hello'), true)
  assert.equal(body.includes('--- stderr ---'), true)
  assert.equal(body.includes('err'), true)
  fs.unlinkSync(dest)

  const blocked = path.join(dir, 'missing-parent', `nope-${Date.now()}.txt`)
  const kept = commandReply({
    code: 0,
    stdout: `${'B'.repeat(9000)}TAIL-SAVE`,
    stderr: 'ERR-SAVE',
    ulozitDo: blocked,
    id: `unwritable-${Date.now()}`,
  })
  assert.equal(kept.text.includes(S.prikaz.saveFailed), true)
  assert.equal(kept.text.includes('Command exited with code 0.'), true)
  assert.equal(kept.text.includes(S.prikaz.truncated), true)
  assert.equal(kept.text.includes(kept.file), true)
  assert.equal(fs.existsSync(blocked), false)
  const whole = fs.readFileSync(kept.file, 'utf8')
  assert.equal(whole.includes('TAIL-SAVE'), true)
  assert.equal(whole.includes('ERR-SAVE'), true)
  fs.unlinkSync(kept.file)
})

test('the four shapes are refused before the phone sees them', async () => {
  const cases = [
    ['pm install ai.grokbuild.phone', 'grok-install'],
    ['pm install -r moe.shizuku.privileged.api', 'shizuku-install'],
    ['cmd package install ai.grokbuild.phone', 'grok-install'],
    ['cmd package uninstall --user 0 ai.grokbuild.phone', 'uninstall'],
    ['pm uninstall moe.shizuku.privileged.api', 'uninstall'],
    ['cmd package uninstall moe.shizuku.privileged.api', 'uninstall'],
  ]
  for (const [text, lock] of cases) {
    const { q, sent } = queue(() => true)
    const result = await q.request({ akce: 'prikaz', text })
    assert.equal(sent.length, 0, text)
    assert.equal(commandLock(text), lock)
    assert.equal(result.text, lockText(lock))
    assert.equal(result.text.length > 0, true)
  }
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'prikaz', text: 'pm path ai.grokbuild.phone' })
  assert.equal(commandLock('pm path ai.grokbuild.phone'), null)
  assert.equal(commandLock('echo pm install ai.grokbuild.phone'), null)
  assert.equal(sent.length, 1)
  assert.equal(sent[0].text, 'pm path ai.grokbuild.phone')
  q.onPhone({
    type: 'device_result',
    id: sent[0].id,
    code: 0,
    stdout: 'package:/system',
    stderr: '',
    timedOut: false,
    binderUp: true,
  })
  assert.equal((await pending).text.includes('package:/system'), true)
})

test('skript sentences are the product sentences', () => {
  const stored = deviceSentences().skript
  assert.equal(stored.limitSeconds, 60)
  assert.equal(stored.empty, 'Script is empty. Provide script text or a script file path on the PC.')
  assert.equal(stored.missingFile, 'Script did not run. File not found on the PC. Check the path and try again.')
  assert.equal(stored.noPhone, 'Script did not run. Phone is not connected. Try again once it is connected.')
  assert.equal(stored.noShizuku, 'Script did not run. Shizuku-Next is not running on the phone. Start it and try again.')
  assert.equal(stored.stopped, 'The script is no longer running on the phone and will not remain there.')
  assert.equal(stored.finished.replaceAll('{code}', '0'), 'Script exited with code 0.')
  assert.equal(timeoutText('skript', 60), 'Script timed out. The limit was 1 minute. Try again with a longer timeout.')
  const longer = timeoutText('skript', 90)
  assert.equal(longer.includes('90 seconds'), true)
  assert.equal(longer.includes('1 minute'), false)
  assert.equal(longer.startsWith('Script timed out.'), true)
  assert.equal(longer.endsWith('Try again with a longer timeout.'), true)
  assert.equal(/adb|wireless|debug/i.test(stored.noShizuku), false)
  assert.equal(/adb|wireless|debug/i.test(noPhoneText('skript')), false)
})

test('an empty script and a missing file never reach the phone', async () => {
  fs.mkdirSync(commandOutputDir(), { recursive: true })
  const empty = queue(() => true)
  const emptyText = await empty.q.request({ akce: 'skript', text: ' \n' })
  assert.equal(emptyText.text, S.skript.empty)
  assert.equal(empty.sent.length, 0)
  assert.equal(empty.clock.pending().length, 0)

  const dir = fs.mkdtempSync(path.join(commandOutputDir(), 'skript-missing-'))
  const missing = queue(() => true)
  const missingText = await missing.q.request({ akce: 'skript', cesta: path.join(dir, 'missing.sh') })
  assert.equal(missingText.text, S.skript.missingFile)
  assert.equal(missing.sent.length, 0)

  const folder = queue(() => true)
  const folderText = await folder.q.request({ akce: 'skript', cesta: dir })
  assert.equal(folderText.text, S.skript.missingFile)
  assert.equal(folder.sent.length, 0)

  const blankFile = path.join(dir, 'empty.sh')
  fs.writeFileSync(blankFile, '  \n', 'utf8')
  const blank = queue(() => true)
  const blankText = await blank.q.request({ akce: 'skript', cesta: blankFile })
  assert.equal(blankText.text, S.skript.empty)
  assert.equal(blank.sent.length, 0)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('a script file is the text the phone runs', async () => {
  fs.mkdirSync(commandOutputDir(), { recursive: true })
  const dir = fs.mkdtempSync(path.join(commandOutputDir(), 'skript-file-'))
  const file = path.join(dir, 'anchor.sh')
  fs.writeFileSync(file, 'echo anchor-25\n', 'utf8')
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'skript', cesta: file })
  assert.equal(sent[0].akce, 'skript')
  assert.equal(sent[0].casSekund, 60)
  assert.equal(sent[0].text, 'echo anchor-25\n')
  assert.equal(sent[0].text.includes(file), false)
  q.onPhone({ type: 'device_started', id: sent[0].id })
  q.onPhone({
    type: 'device_result',
    id: sent[0].id,
    code: 0,
    stdout: 'anchor-25',
    stderr: '',
    timedOut: false,
    binderUp: true,
    ran: true,
  })
  const text = (await pending).text
  assert.equal(text, 'Script exited with code 0.\nanchor-25')
  assert.equal(text.includes('Script did not run.'), false)
  assert.equal(text.includes('Command exited'), false)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('a missing phone socket returns the script sentence', async () => {
  const { q, sent, clock } = queue(() => false)
  const result = await q.request({ akce: 'skript', text: 'echo hi' })
  assert.equal(result.text, S.skript.noPhone)
  assert.equal(sent.length, 1)
  assert.equal(clock.pending().length, 0)
  assert.equal(/adb|wireless|debug/i.test(result.text), false)
})

test('a pretended missing binder returns the script shizuku sentence', async () => {
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'skript', text: 'echo hi' })
  q.onPhone({ type: 'device_started', id: sent[0].id })
  q.onPhone({ type: 'device_result', id: sent[0].id, binderUp: false, ran: false, text: 'ignored' })
  const text = (await pending).text
  assert.equal(text, S.skript.noShizuku)
  assert.equal(/adb|wireless|debug/i.test(text), false)
  assert.equal(commandReply({ akce: 'skript', binderUp: false }).text, text)
})

test('the bridge waits the script limit plus grace and then sends only the time sentence', async () => {
  const { q, sent, clock } = queue(() => true)
  const pending = q.request({ akce: 'skript', text: 'echo hi' })
  assert.equal(sent[0].casSekund, 60)
  assert.equal(sent[0].sentences.finished, 'Script exited with code {code}.')
  assert.equal(sent[0].sentences.stopped, S.skript.stopped)
  q.onPhone({ type: 'device_started', id: sent[0].id })
  clock.advance((60 + DEVICE_GRACE_SECONDS) * 1000)
  const text = (await pending).text
  assert.equal(text, timeoutText('skript', 60))
  assert.equal(text.includes(S.skript.stopped), false)
})

test('a finished script shows its code and a timeout keeps the text already read', async () => {
  const failed = commandReply({ akce: 'skript', code: 4, stdout: 'out', stderr: 'err' })
  assert.equal(failed.text, 'Script exited with code 4.\nout\nerr')
  assert.equal(failed.text.includes('Script did not run.'), false)
  assert.equal(failed.file, null)

  const timed = commandReply({
    akce: 'skript',
    code: 137,
    stdout: 'partial',
    stderr: '',
    timedOut: true,
    limitSeconds: 60,
  })
  assert.equal(
    timed.text,
    `${timeoutText('skript', 60)}\npartial\n${S.skript.stopped}`,
  )
})

test('a long script keeps an 8 KiB beginning and the marked whole file', () => {
  const id = `script-long-${Date.now()}`
  const tail = 'SCRIPT-TAIL-UNIQUE'
  const err = 'SCRIPT-ERR-UNIQUE'
  const stdout = `${'S'.repeat(9000)}${tail}`
  const reply = commandReply({ akce: 'skript', code: 0, stdout, stderr: err, id })
  const sentence = S.prikaz.truncated
  assert.equal(reply.file.startsWith(commandOutputDir()), true)
  assert.equal(reply.text.includes(sentence + reply.file), true)
  assert.equal(reply.text.includes('Script exited with code 0.'), true)
  assert.equal(reply.text.includes(tail), false)
  assert.equal(reply.text.includes(err), false)
  const beginning = reply.text.split('\n')[1]
  assert.equal(Buffer.byteLength(beginning), OUTPUT_BEGINNING_BYTES)
  const stored = fs.readFileSync(reply.file, 'utf8')
  assert.equal(stored.includes('--- stdout ---'), true)
  assert.equal(stored.includes('--- stderr ---'), true)
  assert.equal(stored.includes(tail), true)
  assert.equal(stored.includes(err), true)
  fs.unlinkSync(reply.file)
})

test('last lines of an empty output are only the finished sentence', () => {
  for (const akce of ['prikaz', 'skript']) {
    const reply = commandReply({ akce, code: 0, stdout: '', stderr: '', cast: [{ druh: 'poslednich', pocet: 12 }] })
    assert.equal(reply.text.includes(S.prikaz.noPart), false)
    assert.equal(reply.text.startsWith(akce === 'prikaz' ? 'Command exited with code 0.' : 'Script exited with code 0.'), true)
    assert.equal(reply.text.split('\n').length, 1)
  }
})

test('a line range past the end and missing text still name the missing part', () => {
  const range = commandReply({
    akce: 'skript',
    code: 0,
    stdout: 'only',
    stderr: '',
    cast: [{ druh: 'radky', od: 5, do: 9 }],
  })
  assert.equal(range.text.includes(S.prikaz.noPart), true)
  assert.equal(range.text.startsWith('Script exited with code 0.'), true)
  const missing = commandReply({
    akce: 'prikaz',
    code: 4,
    stdout: 'alpha',
    stderr: '',
    cast: [{ druh: 'obsahuje', text: 'not-here' }],
  })
  assert.equal(missing.text.includes(S.prikaz.noPart), true)
  assert.equal(missing.text.startsWith('Command exited with code 4.'), true)
})

test('konec is the last lines and two parts are not chosen', () => {
  const lines = ['one', 'two', 'TAIL-UNIQUE']
  const konec = commandReply({
    akce: 'skript',
    code: 0,
    stdout: lines.join('\n'),
    stderr: '',
    cast: [{ druh: 'poslednich', pocet: 2 }],
  })
  assert.equal(konec.text, 'Script exited with code 0.\ntwo\nTAIL-UNIQUE')
  assert.equal(konec.text.includes(S.prikaz.truncated), false)
  const both = commandReply({
    akce: 'skript',
    code: 0,
    stdout: lines.join('\n'),
    stderr: '',
    cast: [{ druh: 'poslednich', pocet: 1 }, { druh: 'radky', od: 1, do: 1 }],
  })
  assert.equal(both.text.includes(S.prikaz.twoParts), true)
  assert.equal(both.text.includes('one'), true)
  assert.equal(both.text.includes('two'), true)
  assert.equal(both.text.startsWith('Script exited with code 0.'), true)
})

test('a long output keeps the code sentence, the beginning, and a marked file', () => {
  const id = `order-long-${Date.now()}`
  const stdout = 'S'.repeat(9000)
  const reply = commandReply({ akce: 'prikaz', code: 0, stdout, stderr: 'ERR-MARK', id })
  const sentence = S.prikaz.truncated
  assert.equal(reply.text.startsWith('Command exited with code 0.'), true)
  assert.equal(reply.text.includes(sentence + reply.file), true)
  const stored = fs.readFileSync(reply.file, 'utf8')
  assert.equal(stored.includes('--- stdout ---'), true)
  assert.equal(stored.includes('--- stderr ---'), true)
  assert.equal(stored.includes('ERR-MARK'), true)
  fs.unlinkSync(reply.file)
})

test('the agent-visible body keeps the order the streams were produced', () => {
  fs.mkdirSync(commandOutputDir(), { recursive: true })
  const dir = fs.mkdtempSync(path.join(commandOutputDir(), 'order-'))
  const dest = path.join(dir, 'whole.txt')
  const reply = commandReply({
    akce: 'skript',
    code: 0,
    stdout: 'out\nout',
    stderr: 'err',
    ordered: 'out\nerr\nout',
    ulozitDo: dest,
  })
  assert.equal(reply.text.startsWith('Script exited with code 0.\nout\nerr\nout\n'), true)
  assert.equal(reply.text.includes(S.prikaz.saved + dest), true)
  const stored = fs.readFileSync(dest, 'utf8')
  assert.equal(stored.includes('--- stdout ---\nout\nout\n--- stderr ---\nerr\n'), true)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('strict is a flag and the script text stays unprefixed on the bridge', async () => {
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'skript', text: 'echo hi', strict: true })
  assert.equal(sent[0].strict, true)
  assert.equal(sent[0].text, 'echo hi')
  q.onPhone({ type: 'device_result', id: sent[0].id, code: 0, stdout: 'hi', stderr: '', timedOut: false, binderUp: true, ran: true })
  assert.equal((await pending).text.startsWith('Script exited with code 0.'), true)
})

test('a prikaz file keeps dollars and command substitution', async () => {
  const dir = fs.mkdtempSync(path.join(commandOutputDir(), 'prikaz-cesta-'))
  const file = path.join(dir, 'sdk.sh')
  const body = 'echo sdk=$(getprop ro.build.version.sdk)\n'
  fs.writeFileSync(file, body, 'utf8')
  const source = commandSource({ cesta: file })
  assert.equal(source.text, body)
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'prikaz', cesta: file })
  assert.equal(sent.length, 1)
  assert.equal(sent[0].text, body)
  assert.equal(sent[0].text.includes('$(getprop ro.build.version.sdk)'), true)
  q.onPhone({ type: 'device_result', id: sent[0].id, code: 0, stdout: 'sdk=37', stderr: '', timedOut: false, binderUp: true, ran: true })
  assert.equal((await pending).text.includes('sdk=37'), true)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('stav during a command returns before that command and leaves it running', async () => {
  const busy = S.stav.busy
  const { q, sent } = queue(() => true)
  const prikaz = q.request({ akce: 'prikaz', text: 'echo MARKER-PRIKAZ; sleep 8' })
  const first = await q.request({ akce: 'stav' })
  const second = await q.request({ akce: 'stav' })
  assert.equal(first.text, busy)
  assert.equal(second.text, busy)
  assert.equal(sent.length, 1)
  assert.equal(sent[0].akce, 'prikaz')
  let prikazText = ''
  const done = prikaz.then((result) => {
    prikazText = result.text
  })
  await Promise.resolve()
  assert.equal(prikazText, '')
  q.onPhone({
    type: 'device_result',
    id: sent[0].id,
    code: 0,
    stdout: 'MARKER-PRIKAZ',
    stderr: '',
    timedOut: false,
    binderUp: true,
    ran: true,
  })
  await done
  assert.equal(prikazText.includes('MARKER-PRIKAZ'), true)
  assert.equal(prikazText.startsWith('Command exited with code 0.'), true)
})

test('stav during a script returns before that script and leaves it running', async () => {
  const busy = S.stav.busy
  const { q, sent } = queue(() => true)
  const skript = q.request({ akce: 'skript', text: 'echo MARKER-SKRIPT' })
  const stav = await q.request({ akce: 'stav' })
  assert.equal(stav.text, busy)
  assert.equal(sent.length, 1)
  assert.equal(sent[0].akce, 'skript')
  q.onPhone({
    type: 'device_result',
    id: sent[0].id,
    code: 0,
    stdout: 'MARKER-SKRIPT',
    stderr: '',
    timedOut: false,
    binderUp: true,
    ran: true,
  })
  const done = await skript
  assert.equal(done.text.includes('MARKER-SKRIPT'), true)
})

test('an idle stav still asks the phone for the foreground app', async () => {
  const { q, sent } = queue(() => true)
  const pending = q.request({ akce: 'stav' })
  assert.equal(sent.length, 1)
  assert.equal(sent[0].akce, 'stav')
  const reply = stavText({
    binderUp: true,
    controlOn: false,
    name: 'Grok Build',
    pkg: 'ai.grokbuild.phone',
  })
  q.onPhone({ type: 'device_result', id: sent[0].id, text: reply })
  const result = await pending
  assert.equal(result.text, reply)
  assert.equal(result.text.includes('Grok Build'), true)
  assert.equal(result.text.includes('ai.grokbuild.phone'), true)
  assert.equal(result.text.includes('Another request is still running'), false)
})

test('the four shapes in a script are refused before the phone sees them', async () => {
  fs.mkdirSync(commandOutputDir(), { recursive: true })
  const dir = fs.mkdtempSync(path.join(commandOutputDir(), 'skript-lock-'))
  const file = path.join(dir, 'lock.sh')
  fs.writeFileSync(file, 'pm install ai.grokbuild.phone\n', 'utf8')
  const { q, sent } = queue(() => true)
  const result = await q.request({ akce: 'skript', cesta: file })
  assert.equal(sent.length, 0)
  assert.equal(result.text, lockText('grok-install'))
  assert.equal(result.text, S.prikaz.lockGrokInstall)
  fs.rmSync(dir, { recursive: true, force: true })
})

test('snimek is a device action and names 30 seconds unless a positive count is given', async () => {
  assert.equal(deviceAction({ akce: 'snimek' }), 'snimek')
  assert.equal(deviceAction({ akce: 'Snimek' }), 'snimek')
  assert.equal(deviceAction({}), null)
  const stored = deviceSentences().snimek
  assert.equal(stored.limitSeconds, 30)
  assert.equal(stored.saved, 'Screenshot saved.')
  assert.equal(stored.noPhone, 'Screenshot failed. Phone is not connected. Try again once it is connected.')
  assert.equal(stored.noShizuku, 'Screenshot failed. Shizuku-Next is not running on the phone. Start it and try again.')
  assert.equal(stored.failed, 'Screenshot failed.')
  assert.equal(stored.failedNext, 'Fix the issue reported by the phone and try again.')
  assert.equal(timeoutText('snimek', 30), 'Screenshot timed out. The limit was 30 seconds. Try again with a longer timeout.')
  const four = timeoutText('snimek', 4)
  assert.equal(four.includes('4 seconds'), true)
  assert.equal(four.includes('30 seconds'), false)

  const dir = tempDir()
  try {
    const cases = [
      [{ akce: 'snimek' }, 30, undefined],
      [{ akce: 'snimek', casSekund: 45 }, 45, undefined],
      [{ akce: 'snimek', casSekund: 0 }, 30, undefined],
      [{ akce: 'snimek', casSekund: -4 }, 30, undefined],
      [{ akce: 'snimek', zkouskaCekatSekund: 9 }, 30, 9],
      [{ akce: 'snimek', zkouskaCekatSekund: 0 }, 30, undefined],
      [{ akce: 'snimek', zkouskaCekatSekund: 2.5 }, 30, undefined],
    ]
    for (const [body, limit, wait] of cases) {
      const row = queue(() => true, manualClock(), dir)
      const pending = row.q.request(body)
      assert.equal(row.sent[0].casSekund, limit)
      assert.equal(row.sent[0].sentences, undefined)
      assert.equal(row.sent[0].zkouskaCekatSekund, wait)
      row.q.onPhone({ type: 'device_result', id: row.sent[0].id, ok: false, binderUp: true, stderr: '' })
      await pending
    }
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a missing phone socket returns the screenshot sentence', async () => {
  const dir = tempDir()
  try {
    const { q, sent, clock } = queue(() => false, manualClock(), dir)
    const result = await q.request({ akce: 'snimek' })
    assert.equal(result.text, S.snimek.noPhone)
    assert.equal(sent.length, 1)
    assert.equal(clock.pending().length, 0)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a screenshot without a binder returns the shizuku sentence', async () => {
  const dir = tempDir()
  try {
    const { q, sent } = queue(() => true, manualClock(), dir)
    const pending = q.request({ akce: 'snimek' })
    q.onPhone({ type: 'device_result', id: sent[0].id, binderUp: false, ok: false, stderr: 'status 1' })
    const text = (await pending).text
    assert.equal(text, S.snimek.noShizuku)
    assert.equal(/adb|wireless|debug/i.test(text), false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a valid screenshot is one png and the saved sentence', async () => {
  const dir = tempDir()
  try {
    const { q, sent } = queue(() => true, manualClock(), dir)
    const pending = q.request({
      akce: 'snimek',
      cast: [{ druh: 'poslednich', pocet: 2 }, { druh: 'obsahuje', text: 'x' }],
      ulozitDo: path.join(dir, 'should-not-matter'),
    })
    q.onPhone({
      type: 'device_result',
      id: sent[0].id,
      ok: true,
      timedOut: false,
      binderUp: true,
      stderr: '',
      png: PNG_B64,
    })
    const text = (await pending).text
    const lines = text.split('\n')
    assert.equal(lines[0], 'Screenshot saved.')
    assert.equal(lines.length, 2)
    assert.equal(lines[1].startsWith(dir), true)
    assert.equal(text.includes(S.prikaz.twoParts), false)
    assert.equal(text.includes(S.prikaz.saveFailed), false)
    const stored = fs.readFileSync(lines[1])
    assert.equal(stored.subarray(0, 8).equals(PNG_BYTES.subarray(0, 8)), true)
    assert.deepEqual(pngNames(dir), [`snimek-${sent[0].id}.png`])
    assert.equal(fs.existsSync(path.join(dir, 'should-not-matter')), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('bytes that are not a png and bad base64 leave no file', async () => {
  const dir = tempDir()
  try {
    const badBytes = queue(() => true, manualClock(), dir)
    const badPending = badBytes.q.request({ akce: 'snimek' })
    badBytes.q.onPhone({
      type: 'device_result',
      id: badBytes.sent[0].id,
      ok: true,
      binderUp: true,
      stderr: '',
      png: Buffer.from('status 1').toString('base64'),
    })
    const badText = (await badPending).text
    assert.equal(badText.startsWith('Screenshot failed.'), true)
    assert.equal(badText.includes('Screenshot saved.'), false)
    assert.equal(pngNames(dir).length, 0)

    const bad64 = queue(() => true, manualClock(), dir)
    const bad64Pending = bad64.q.request({ akce: 'snimek' })
    bad64.q.onPhone({
      type: 'device_result',
      id: bad64.sent[0].id,
      ok: true,
      binderUp: true,
      stderr: 'status 1',
      png: '###not-base64###',
    })
    const bad64Text = (await bad64Pending).text
    assert.equal(bad64Text.startsWith('Screenshot failed.'), true)
    assert.equal(bad64Text.includes('Screenshot saved.'), false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a timed out screenshot keeps the named limit and no png', async () => {
  const dir = tempDir()
  try {
    const first = queue(() => true, manualClock(), dir)
    const firstPending = first.q.request({ akce: 'snimek' })
    first.q.onPhone({
      type: 'device_result',
      id: first.sent[0].id,
      ok: true,
      timedOut: true,
      binderUp: true,
      stderr: '',
      png: PNG_B64,
    })
    assert.equal((await firstPending).text, timeoutText('snimek', 30))
    assert.equal(pngNames(dir).length, 0)

    const longer = queue(() => true, manualClock(), dir)
    const longerPending = longer.q.request({ akce: 'snimek', casSekund: 45 })
    longer.q.onPhone({
      type: 'device_result',
      id: longer.sent[0].id,
      timedOut: true,
      binderUp: true,
      ok: true,
      png: PNG_B64,
    })
    const named = (await longerPending).text
    assert.equal(named.includes('45 seconds'), true)
    assert.equal(named.includes('30 seconds'), false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a failed screenshot keeps the phone sentence and writes no png', async () => {
  const dir = tempDir()
  try {
    const withErr = queue(() => true, manualClock(), dir)
    const withPending = withErr.q.request({ akce: 'snimek' })
    withErr.q.onPhone({
      type: 'device_result',
      id: withErr.sent[0].id,
      ok: false,
      binderUp: true,
      stderr: 'status 1',
    })
    assert.equal(
      (await withPending).text,
      `Screenshot failed.\nstatus 1\n${S.snimek.failedNext}`,
    )

    const empty = queue(() => true, manualClock(), dir)
    const emptyPending = empty.q.request({ akce: 'snimek' })
    empty.q.onPhone({
      type: 'device_result',
      id: empty.sent[0].id,
      ok: false,
      binderUp: true,
      stderr: '',
    })
    const text = (await emptyPending).text
    assert.equal(text, `Screenshot failed.\n${S.snimek.failedNext}`)
    assert.equal(text.includes('\n\n'), false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a long phone sentence keeps an 8 KiB beginning and the marked whole file', async () => {
  const dir = tempDir()
  try {
    const tail = 'TAIL-UNIQUE'
    const stderr = `${'A'.repeat(9000)}${tail}`
    const { q, sent } = queue(() => true, manualClock(), dir)
    const pending = q.request({ akce: 'snimek' })
    q.onPhone({
      type: 'device_result',
      id: sent[0].id,
      ok: false,
      binderUp: true,
      stderr,
    })
    const text = (await pending).text
    const sentence = S.prikaz.truncated
    assert.equal(text.includes(sentence), true)
    const file = text.slice(text.indexOf(sentence) + sentence.length).split('\n')[0]
    assert.equal(file.endsWith('.txt'), true)
    assert.equal(text.includes(tail), false)
    const beginning = text.split('\n')[1]
    assert.equal(Buffer.byteLength(beginning) <= OUTPUT_BEGINNING_BYTES, true)
    assert.equal(Buffer.byteLength(beginning), OUTPUT_BEGINNING_BYTES)
    const stored = fs.readFileSync(file, 'utf8')
    assert.equal(stored.includes('--- stdout ---'), true)
    assert.equal(stored.includes('--- stderr ---'), true)
    assert.equal(stored.includes(tail), true)
    assert.equal(stored.includes(stderr.slice(OUTPUT_BEGINNING_BYTES)), true)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a screenshot directory that cannot be written does not claim the file', async () => {
  const dir = tempDir()
  const blocker = path.join(dir, 'blocked')
  fs.writeFileSync(blocker, 'nope')
  try {
    const { q, sent } = queue(() => true, manualClock(), blocker)
    const pending = q.request({ akce: 'snimek' })
    q.onPhone({
      type: 'device_result',
      id: sent[0].id,
      ok: true,
      binderUp: true,
      stderr: '',
      png: PNG_B64,
    })
    const text = (await pending).text
    assert.equal(text.includes('Screenshot saved.'), false)
    assert.equal(text.includes('.png.part'), false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a late screenshot result after the limit writes no png', async () => {
  const dir = tempDir()
  try {
    const { q, sent, clock } = queue(() => true, manualClock(), dir)
    const pending = q.request({ akce: 'snimek' })
    clock.advance((30 + DEVICE_GRACE_SECONDS) * 1000)
    assert.equal((await pending).text, timeoutText('snimek', 30))
    const accepted = q.onPhone({
      type: 'device_result',
      id: sent[0].id,
      ok: true,
      binderUp: true,
      png: PNG_B64,
    })
    assert.equal(accepted, false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('stav waits behind a screenshot and does not say another request is running', async () => {
  const dir = tempDir()
  try {
    const { q, sent } = queue(() => true, manualClock(), dir)
    const shot = q.request({ akce: 'snimek' })
    let stavText = ''
    const stav = q.request({ akce: 'stav' }).then((result) => {
      stavText = result.text
    })
    await Promise.resolve()
    assert.equal(stavText, '')
    q.onPhone({
      type: 'device_result',
      id: sent[0].id,
      ok: true,
      binderUp: true,
      stderr: '',
      png: PNG_B64,
    })
    await shot
    assert.equal(sent.length, 2)
    assert.equal(sent[1].akce, 'stav')
    q.onPhone({ type: 'device_result', id: sent[1].id, text: 'from-stav' })
    await stav
    assert.equal(stavText, 'from-stav')
    assert.equal(stavText.includes('Another request is still running'), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('the screenshot limit starts when it is sent, not while a command is ahead of it', async () => {
  const dir = tempDir()
  try {
    const { q, sent, clock } = queue(() => true, manualClock(), dir)
    const command = q.request({ akce: 'prikaz', text: 'echo hold' })
    let shotText = ''
    const shot = q.request({ akce: 'snimek', casSekund: 3 }).then((result) => {
      shotText = result.text
    })
    assert.equal(sent.length, 1)
    assert.equal(sent[0].akce, 'prikaz')
    clock.advance((3 + DEVICE_GRACE_SECONDS) * 1000 + 1000)
    await Promise.resolve()
    assert.equal(shotText, '')
    assert.equal(pngNames(dir).length, 0)

    q.onPhone({ type: 'device_result', id: sent[0].id, text: 'hold-done' })
    await command
    assert.equal(sent.length, 2)
    assert.equal(sent[1].akce, 'snimek')
    assert.equal(sent[1].casSekund, 3)
    assert.equal(clock.pending().length, 1)
    assert.equal(clock.pending()[0].ms, (3 + DEVICE_GRACE_SECONDS) * 1000)

    clock.advance((3 + DEVICE_GRACE_SECONDS) * 1000 - 1)
    await Promise.resolve()
    assert.equal(shotText, '')
    clock.advance(1)
    await shot
    assert.equal(shotText.includes('3 seconds'), true)
    assert.equal(shotText.includes('30 seconds'), false)
    assert.equal(pngNames(dir).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

const DOWNLOADED = () => S.stahnout.downloaded
const ON_PHONE = () => S.stahnout.onPhone
const REPLACED = () => S.stahnout.replaced
const IS_FOLDER = () => S.stahnout.isFolder
const MISSING_FOLDER = () => S.stahnout.missingFolder
const MISSING_PHONE = () => S.stahnout.missingOnPhone
const MISSING_COMPUTER = () => S.stahnout.missingOnComputer
const TOO_BIG = () => S.stahnout.tooBig
const BLOCKED_KIND = () => S.stahnout.blockedKind
const APK_INSTALL = () => S.stahnout.apkInstall
const REPLACED_COMPUTER = () => S.stahnout.replacedOnComputer
const CANNOT_SAVE = () => S.stahnout.cannotSave
const MISSING_DOWNLOAD_PATH = () => S.stahnout.missingPath
const MISSING_UPLOAD_PATH = () => S.nahrat.missingPath
const MISSING_SLOZKA = () => S.nahrat.missingFolderParam
const BAD_DOWNLOAD = () => S.stahnout.badParam
const BAD_UPLOAD = () => S.nahrat.badParam
const RUNNING = () => S.stahnout.running
const NO_PHONE_FILE = () => S.stahnout.noPhone

function withExt(ext) {
  const text = BLOCKED_KIND().replaceAll('{ext}', ext)
  if (ext === '.apk') return `${text}\n${APK_INSTALL()}`
  return text
}
const NO_SHIZUKU_FILE = () => S.stahnout.noShizuku
const FIVE_MINUTES = () => timeoutText('stahnout', 300)

test('stahnout and nahrat are device actions and an empty body is not', () => {
  assert.equal(deviceAction({ akce: 'stahnout' }), 'stahnout')
  assert.equal(deviceAction({ akce: 'nahrat' }), 'nahrat')
  assert.equal(deviceAction({ akce: 'Stahnout' }), 'stahnout')
  assert.equal(deviceAction(null), null)
  assert.equal(deviceAction({}), null)
  assert.equal(deviceAction({ akce: '' }), null)
  assert.equal(deviceSentences().stahnout.limitSeconds, 300)
  assert.equal(deviceSentences().nahrat.limitSeconds, 300)
  for (const akce of ['stahnout', 'nahrat']) {
    const row = deviceSentences()[akce]
    assert.equal(row.downloaded, DOWNLOADED())
    assert.equal(row.onPhone, ON_PHONE())
    assert.equal(row.replaced, REPLACED())
    assert.equal(row.isFolder, IS_FOLDER())
    assert.equal(row.missingFolder, MISSING_FOLDER())
    assert.equal(row.missingOnPhone, MISSING_PHONE())
    assert.equal(row.missingOnComputer, MISSING_COMPUTER())
    assert.equal(row.tooBig, TOO_BIG())
    assert.equal(row.blockedKind, BLOCKED_KIND())
    assert.equal(row.apkInstall, APK_INSTALL())
    assert.equal(row.running, RUNNING())
    assert.equal(row.noPhone, NO_PHONE_FILE())
    assert.equal(row.noShizuku, NO_SHIZUKU_FILE())
  }
  const mb = RAW_MAX_BYTES / (1024 * 1024)
  assert.equal(TOO_BIG().includes(String(mb)), true)
  assert.equal(TOO_BIG().includes('MB'), true)
  assert.equal(deviceSentences().stahnout.replacedOnComputer, REPLACED_COMPUTER())
  assert.equal(deviceSentences().stahnout.cannotSave, CANNOT_SAVE())
  assert.equal(deviceSentences().stahnout.missingPath, MISSING_DOWNLOAD_PATH())
  assert.equal(deviceSentences().stahnout.badParam, BAD_DOWNLOAD())
  assert.equal(deviceSentences().nahrat.missingPath, MISSING_UPLOAD_PATH())
  assert.equal(deviceSentences().nahrat.missingFolderParam, MISSING_SLOZKA())
  assert.equal(deviceSentences().nahrat.badParam, BAD_UPLOAD())
  assert.equal(
    RUNNING().replaceAll('{limit}', formatLimit(300)).includes(formatLimit(300)),
    true,
  )
  assert.equal(timeoutText('stahnout', 300), FIVE_MINUTES())
  assert.equal(timeoutText('nahrat', 300), FIVE_MINUTES())
  const ninety = timeoutText('nahrat', 90)
  assert.equal(ninety.includes('90 seconds'), true)
  assert.equal(ninety.includes('5 minutes'), false)
})

test('phonePayload for a transfer has the copy cap and no sentences', () => {
  const down = phonePayload({
    id: '4',
    akce: 'stahnout',
    limitSeconds: 300,
    body: { cesta: '/data/local/tmp/pozdrav.txt', zkouskaCekatSekund: 305 },
    baseName: 'pozdrav.txt',
  })
  assert.equal(Object.hasOwn(down, 'sentences'), false)
  assert.equal(down.maxBytes, RAW_MAX_BYTES)
  assert.deepEqual(down.blockedExt, [...BLOCKED_EXT])
  assert.equal(down.cesta, '/data/local/tmp/pozdrav.txt')
  assert.equal(down.zkouskaCekatSekund, 305)
  const up = phonePayload({
    id: '5',
    akce: 'nahrat',
    limitSeconds: 90,
    body: { slozka: '/data/local/tmp/box' },
    baseName: 'pozdrav.txt',
  })
  assert.equal(Object.hasOwn(up, 'sentences'), false)
  assert.equal(up.maxBytes, RAW_MAX_BYTES)
  assert.deepEqual(up.blockedExt, [...BLOCKED_EXT])
  assert.equal(up.jmeno, 'pozdrav.txt')
  assert.equal(up.slozka, '/data/local/tmp/box')
})

test('byte gates call the blocked extension and the cap before any read', () => {
  let read = false
  let stated = false
  const blocked = prepareByteRead('C:\\drop\\clip.apk', {
    statSync() {
      stated = true
      return { size: 4, isFile: () => true }
    },
    readFileSync() {
      read = true
      return Buffer.from('x')
    },
  })
  assert.equal(blocked.ok, false)
  assert.equal(blocked.status, 415)
  assert.equal(stated, false)
  assert.equal(read, false)
  assert.equal(isBlockedExt('C:\\drop\\clip.apk'), true)
  const over = prepareByteRead('C:\\drop\\note.txt', {
    statSync() {
      return { size: RAW_MAX_BYTES + 1, isFile: () => true }
    },
    readFileSync() {
      read = true
      return Buffer.from('x')
    },
  })
  assert.equal(over.ok, false)
  assert.equal(over.status, 413)
  assert.equal(read, false)
  assert.equal(prepareByteWrite('clip.apk', 4).status, 415)
  assert.equal(prepareByteWrite('note.txt', RAW_MAX_BYTES + 1).status, 413)
  assert.equal(prepareByteWrite('note.txt', RAW_MAX_BYTES).ok, true)
})

test('a missing computer file, a blocked kind, and a file over the cap never start a transfer', async () => {
  const dir = tempDir()
  const out = tempDir()
  try {
    const missing = queue(() => true, manualClock(), out)
    const missingText = (await missing.q.request({
      akce: 'nahrat',
      cesta: path.join(dir, 'neni.txt'),
      slozka: '/data/local/tmp/box',
    })).text
    assert.equal(missingText, MISSING_COMPUTER())
    assert.equal(missing.sent.length, 0)

    const folder = queue(() => true, manualClock(), out)
    const folderText = (await folder.q.request({
      akce: 'nahrat',
      cesta: dir,
      slozka: '/data/local/tmp/box',
    })).text
    assert.equal(folderText, IS_FOLDER())
    assert.equal(folderText === MISSING_COMPUTER(), false)
    assert.equal(folder.sent.length, 0)

    const apk = path.join(dir, 'balicek.apk')
    fs.writeFileSync(apk, Buffer.from('not-a-package'))
    const blocked = queue(() => true, manualClock(), out)
    const blockedText = (await blocked.q.request({
      akce: 'nahrat',
      cesta: apk,
      slozka: '/data/local/tmp/box',
    })).text
    assert.equal(blockedText, withExt('.apk'))
    assert.equal(blockedText.includes('.apk'), true)
    assert.equal(blockedText.includes(APK_INSTALL()), true)
    assert.equal(blocked.sent.length, 0)

    const mp4 = path.join(dir, 'clip.mp4')
    fs.writeFileSync(mp4, Buffer.from('not-a-video'))
    const video = queue(() => true, manualClock(), out)
    const videoText = (await video.q.request({
      akce: 'nahrat',
      cesta: mp4,
      slozka: '/data/local/tmp/box',
    })).text
    assert.equal(videoText, withExt('.mp4'))
    assert.equal(videoText.includes('.mp4'), true)
    assert.equal(videoText.includes(APK_INSTALL()), false)
    assert.equal(video.sent.length, 0)

    const big = queue(() => true, manualClock(), out, {
      statSync() {
        return { size: RAW_MAX_BYTES + 1, isFile: () => true }
      },
    })
    const bigText = (await big.q.request({
      akce: 'nahrat',
      cesta: path.join(dir, 'velky.bin'),
      slozka: '/data/local/tmp/box',
    })).text
    assert.equal(bigText, TOO_BIG())
    assert.equal(big.sent.length, 0)
    assert.equal(uploadSource({ cesta: path.join(dir, 'velky.bin') }, {
      statSync() {
        return { size: RAW_MAX_BYTES + 1, isFile: () => true }
      },
    }).error, TOO_BIG())
    assert.deepEqual(fs.readdirSync(out), [])
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
    fs.rmSync(out, { recursive: true, force: true })
  }
})

test('a download writes the whole file under the phone base name and drops the part', async () => {
  const dir = tempDir()
  try {
    const { q, sent } = queue(() => true, manualClock(), dir)
    const pending = q.request({ akce: 'stahnout', cesta: '/data/local/tmp/sprint5-dir/pozdrav.txt' })
    assert.equal(Object.hasOwn(sent[0], 'sentences'), false)
    assert.equal(sent[0].maxBytes, RAW_MAX_BYTES)
    assert.deepEqual(sent[0].blockedExt, [...BLOCKED_EXT])
    const bytes = Buffer.from('ahoj\n')
    const dest = path.join(dir, 'pozdrav.txt')
    const next = path.join(dir, 'pozdrav-2.txt')
    fs.writeFileSync(dest, Buffer.from('old'))
    const saved = q.writeDownload(sent[0].id, bytes)
    assert.equal(saved.ok, true)
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt.part')), true)
    q.onPhone({
      type: 'device_result',
      id: sent[0].id,
      ok: true,
      binderUp: true,
      length: bytes.length,
    })
    const text = (await pending).text
    assert.equal(text, `${DOWNLOADED()}\n${path.resolve(next)}`)
    assert.equal(text.startsWith(`${DOWNLOADED()}\n`), true)
    assert.equal(text.includes(REPLACED()), false)
    assert.equal(text.includes(REPLACED_COMPUTER()), false)
    assert.equal(fs.readFileSync(dest).equals(Buffer.from('old')), true)
    assert.equal(fs.readFileSync(next).equals(bytes), true)
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt.part')), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('the second upload names the overwrite and the first does not', async () => {
  const dir = tempDir()
  const out = tempDir()
  try {
    const src = path.join(dir, 'pozdrav.txt')
    fs.writeFileSync(src, Buffer.from('ahoj\n'))
    const first = queue(() => true, manualClock(), out)
    const firstPending = first.q.request({
      akce: 'nahrat',
      cesta: src,
      slozka: '/data/local/tmp/sprint5-dir',
    })
    first.q.onPhone({
      type: 'device_result',
      id: first.sent[0].id,
      ok: true,
      binderUp: true,
      replaced: false,
      remotePath: '/data/local/tmp/sprint5-dir/pozdrav.txt',
    })
    const firstText = (await firstPending).text
    assert.equal(firstText, `${ON_PHONE()}\n/data/local/tmp/sprint5-dir/pozdrav.txt`)
    assert.equal(firstText.includes(REPLACED()), false)

    const second = queue(() => true, manualClock(), out)
    const secondPending = second.q.request({
      akce: 'nahrat',
      cesta: src,
      slozka: '/data/local/tmp/sprint5-dir',
    })
    second.q.onPhone({
      type: 'device_result',
      id: second.sent[0].id,
      ok: true,
      binderUp: true,
      replaced: true,
      remotePath: '/data/local/tmp/sprint5-dir/pozdrav.txt',
    })
    const secondText = (await secondPending).text
    assert.equal(
      secondText,
      `${ON_PHONE()}\n/data/local/tmp/sprint5-dir/pozdrav.txt\n${REPLACED()}`,
    )
    assert.deepEqual(fs.readdirSync(out), [])
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
    fs.rmSync(out, { recursive: true, force: true })
  }
})

test('folder, missing paths, size, kind, a down binder, and no socket leave no file', async () => {
  const dir = tempDir()
  try {
    const src = path.join(dir, 'pozdrav.txt')
    fs.writeFileSync(src, Buffer.from('ahoj\n'))
    const cases = [
      [{ isFolder: true }, IS_FOLDER()],
      [{ missingFolder: true }, MISSING_FOLDER()],
      [{ missing: true }, MISSING_COMPUTER()],
      [{ tooBig: true }, TOO_BIG()],
      [{ blocked: true }, withExt('.txt')],
      [{ binderUp: false }, NO_SHIZUKU_FILE()],
    ]
    for (const [flags, sentence] of cases) {
      const { q, sent } = queue(() => true, manualClock(), dir)
      const pending = q.request({ akce: 'nahrat', cesta: src, slozka: '/data/local/tmp/box' })
      q.onPhone({ type: 'device_result', id: sent[0].id, ok: false, binderUp: true, ...flags })
      assert.equal((await pending).text, sentence)
    }
    const offline = queue(() => false, manualClock(), dir)
    const offlineText = (await offline.q.request({
      akce: 'stahnout',
      cesta: '/data/local/tmp/pozdrav.txt',
    })).text
    assert.equal(offlineText, NO_PHONE_FILE())
    const absent = queue(() => true, manualClock(), dir)
    const absentPending = absent.q.request({ akce: 'stahnout', cesta: '/data/local/tmp/neni.txt' })
    absent.q.onPhone({
      type: 'device_result',
      id: absent.sent[0].id,
      missing: true,
      binderUp: true,
    })
    assert.equal((await absentPending).text, MISSING_PHONE())
    const names = fs.readdirSync(dir)
    assert.equal(names.includes('pozdrav.txt.part'), false)
    assert.equal(names.filter((name) => name.endsWith('.part')).length, 0)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a transfer limit deletes the part and the unfinished file and ignores late bytes', async () => {
  const dir = tempDir()
  try {
    const { q, sent, clock } = queue(() => true, manualClock(), dir)
    const command = q.request({ akce: 'prikaz', text: 'echo hold' })
    let text = ''
    const transfer = q.request({
      akce: 'stahnout',
      cesta: '/data/local/tmp/pozdrav.txt',
      casSekund: 3,
    }).then((result) => {
      text = result.text
    })
    clock.advance((3 + DEVICE_GRACE_SECONDS) * 1000 + 1000)
    await Promise.resolve()
    assert.equal(text, '')
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt')), false)
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt.part')), false)

    q.onPhone({ type: 'device_result', id: sent[0].id, text: 'hold-done' })
    await command
    assert.equal(sent[1].akce, 'stahnout')
    assert.equal(sent[1].casSekund, 3)
    assert.equal(Object.hasOwn(sent[1], 'sentences'), false)
    assert.equal(clock.pending()[0].ms, (3 + DEVICE_GRACE_SECONDS) * 1000)

    const bytes = Buffer.from('cast')
    assert.equal(q.writeDownload(sent[1].id, bytes).ok, true)
    fs.writeFileSync(path.join(dir, 'pozdrav.txt'), Buffer.from('nedokonceno'))
    clock.advance((3 + DEVICE_GRACE_SECONDS) * 1000 - 1)
    await Promise.resolve()
    assert.equal(text, '')
    clock.advance(1)
    await transfer
    assert.equal(text.includes('3 seconds'), true)
    assert.equal(text.includes('5 minutes'), false)
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt.part')), false)
    assert.equal(fs.readFileSync(path.join(dir, 'pozdrav.txt')).equals(Buffer.from('nedokonceno')), true)

    const accepted = q.onPhone({
      type: 'device_result',
      id: sent[1].id,
      ok: true,
      binderUp: true,
      length: bytes.length,
      bytes: bytes.toString('base64'),
    })
    assert.equal(accepted, false)
    assert.equal(q.writeDownload(sent[1].id, bytes).ok, false)
    assert.equal(fs.readFileSync(path.join(dir, 'pozdrav.txt')).equals(Buffer.from('nedokonceno')), true)
    assert.equal(fs.existsSync(path.join(dir, 'pozdrav.txt.part')), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('two downloads of one base name keep both contents', async () => {
  const dir = tempDir()
  try {
    async function pull(phonePath, bytes) {
      const run = queue(() => true, manualClock(), dir)
      const pending = run.q.request({ akce: 'stahnout', cesta: phonePath })
      assert.equal(run.q.writeDownload(run.sent[0].id, bytes).ok, true)
      run.q.onPhone({
        type: 'device_result',
        id: run.sent[0].id,
        ok: true,
        binderUp: true,
        length: bytes.length,
      })
      return (await pending).text
    }
    const aaa = Buffer.from('AAA')
    const bbb = Buffer.from('BBB')
    const first = await pull('/data/local/tmp/a/note.txt', aaa)
    assert.equal(first, `${DOWNLOADED()}\n${path.resolve(path.join(dir, 'note.txt'))}`)
    assert.equal(first.startsWith(DOWNLOADED()), true)
    const second = await pull('/data/local/tmp/b/note.txt', bbb)
    assert.equal(second, `${DOWNLOADED()}\n${path.resolve(path.join(dir, 'note-2.txt'))}`)
    assert.equal(second.includes(REPLACED_COMPUTER()), false)
    assert.equal(fs.readFileSync(path.join(dir, 'note.txt')).equals(aaa), true)
    assert.equal(fs.readFileSync(path.join(dir, 'note-2.txt')).equals(bbb), true)
    const third = await pull('/data/local/tmp/c/note.txt', aaa)
    assert.equal(third, `${DOWNLOADED()}\n${path.resolve(path.join(dir, 'note-3.txt'))}`)
    assert.equal(fs.readFileSync(path.join(dir, 'note.txt')).equals(aaa), true)
    assert.equal(fs.readFileSync(path.join(dir, 'note-3.txt')).equals(aaa), true)
    const spaced = Buffer.from('spolu')
    const spaceFirst = await pull('/data/local/tmp/a/muj soubor.txt', spaced)
    assert.equal(spaceFirst, `${DOWNLOADED()}\n${path.resolve(path.join(dir, 'muj soubor.txt'))}`)
    const spaceSecond = await pull('/data/local/tmp/b/muj soubor.txt', Buffer.from('jiny'))
    assert.equal(spaceSecond, `${DOWNLOADED()}\n${path.resolve(path.join(dir, 'muj soubor-2.txt'))}`)
    assert.equal(fs.readFileSync(path.join(dir, 'muj soubor.txt')).equals(spaced), true)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('ulozitDo writes only the named computer path', async () => {
  const out = tempDir()
  const parentRoot = tempDir()
  const parent = path.join(parentRoot, 'pc-save')
  const target = path.join(parent, 'chosen.txt')
  fs.mkdirSync(parent, { recursive: true })
  try {
    const bytes = Buffer.from('chosen')
    const created = queue(() => true, manualClock(), out)
    const pending = created.q.request({
      akce: 'stahnout',
      cesta: '/data/local/tmp/a/note.txt',
      ulozitDo: target,
    })
    assert.equal(created.q.writeDownload(created.sent[0].id, bytes).ok, true)
    created.q.onPhone({
      type: 'device_result',
      id: created.sent[0].id,
      ok: true,
      binderUp: true,
      length: bytes.length,
    })
    const text = (await pending).text
    assert.equal(text, `${DOWNLOADED()}\n${path.resolve(target)}`)
    assert.equal(text.includes(REPLACED_COMPUTER()), false)
    assert.equal(fs.readFileSync(target).equals(bytes), true)
    assert.deepEqual(fs.readdirSync(out), [])

    const next = Buffer.from('updated')
    const again = queue(() => true, manualClock(), out)
    const againPending = again.q.request({
      akce: 'stahnout',
      cesta: '/data/local/tmp/a/note.txt',
      ulozitDo: target,
    })
    assert.equal(again.q.writeDownload(again.sent[0].id, next).ok, true)
    again.q.onPhone({
      type: 'device_result',
      id: again.sent[0].id,
      ok: true,
      binderUp: true,
      length: next.length,
    })
    const againText = (await againPending).text
    assert.equal(againText, `${DOWNLOADED()}\n${path.resolve(target)}\n${REPLACED_COMPUTER()}`)
    assert.equal(fs.readFileSync(target).equals(next), true)
    assert.deepEqual(fs.readdirSync(out), [])

    const folder = tempDir()
    const into = queue(() => true, manualClock(), out)
    const intoPending = into.q.request({
      akce: 'stahnout',
      cesta: '/data/local/tmp/note.txt',
      ulozitDo: folder,
    })
    const folderBytes = Buffer.from('folder')
    assert.equal(into.q.writeDownload(into.sent[0].id, folderBytes).ok, true)
    into.q.onPhone({
      type: 'device_result',
      id: into.sent[0].id,
      ok: true,
      binderUp: true,
      length: folderBytes.length,
    })
    const intoText = (await intoPending).text
    assert.equal(intoText, `${DOWNLOADED()}\n${path.resolve(path.join(folder, 'note.txt'))}`)
    assert.equal(fs.readFileSync(path.join(folder, 'note.txt')).equals(folderBytes), true)
    assert.deepEqual(fs.readdirSync(out), [])
    fs.rmSync(folder, { recursive: true, force: true })
  } finally {
    fs.rmSync(parentRoot, { recursive: true, force: true })
    fs.rmSync(out, { recursive: true, force: true })
  }
})

test('ulozitDo does not create a missing parent', async () => {
  const root = tempDir()
  const out = tempDir()
  try {
    const dest = path.join(root, 'chybi', 'schvalne.txt')
    const run = queue(() => true, manualClock(), out)
    const text = (await run.q.request({
      akce: 'stahnout',
      cesta: '/data/local/tmp/note.txt',
      ulozitDo: dest,
    })).text
    assert.equal(text, CANNOT_SAVE())
    assert.equal(run.sent.length, 0)
    assert.equal(fs.existsSync(path.join(root, 'chybi')), false)
    assert.deepEqual(fs.readdirSync(out), [])
  } finally {
    fs.rmSync(root, { recursive: true, force: true })
    fs.rmSync(out, { recursive: true, force: true })
  }
})

test('a folder download uses the folder sentence and a missing file does not', async () => {
  const dir = tempDir()
  try {
    const folder = queue(() => true, manualClock(), dir)
    const folderPending = folder.q.request({ akce: 'stahnout', cesta: '/data/local/tmp/a' })
    folder.q.onPhone({
      type: 'device_result',
      id: folder.sent[0].id,
      isFolder: true,
      binderUp: true,
    })
    const folderText = (await folderPending).text
    assert.equal(folderText, IS_FOLDER())
    assert.equal(folderText === MISSING_PHONE(), false)
    assert.deepEqual(fs.readdirSync(dir), [])

    const missing = queue(() => true, manualClock(), dir)
    const missingPending = missing.q.request({ akce: 'stahnout', cesta: '/data/local/tmp/neni.txt' })
    missing.q.onPhone({
      type: 'device_result',
      id: missing.sent[0].id,
      missing: true,
      binderUp: true,
    })
    const missingText = (await missingPending).text
    assert.equal(missingText, MISSING_PHONE())
    assert.equal(missingText === IS_FOLDER(), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

test('a bad transfer parameter never reaches the phone', async () => {
  const cases = [
    [{ akce: 'stahnout' }, MISSING_DOWNLOAD_PATH()],
    [{ akce: 'stahnout', text: 'x' }, BAD_DOWNLOAD()],
    [{ akce: 'stahnout', konec: 1 }, BAD_DOWNLOAD()],
    [{ akce: 'stahnout', cesta: '/data/local/tmp/a.txt', slozka: '/data' }, BAD_DOWNLOAD()],
    [{ akce: 'stahnout', cesta: '/data/local/tmp/a.txt', strict: true }, BAD_DOWNLOAD()],
    [{ akce: 'stahnout', cesta: '/data/local/tmp/a.txt', cast: [{ druh: 'poslednich', pocet: 1 }] }, BAD_DOWNLOAD()],
    [{ akce: 'nahrat' }, MISSING_UPLOAD_PATH()],
    [{ akce: 'nahrat', cesta: 'C:\\a.txt' }, MISSING_SLOZKA()],
    [{ akce: 'nahrat', text: 'x' }, BAD_UPLOAD()],
    [{ akce: 'nahrat', ulozitDo: 'C:\\a.txt' }, BAD_UPLOAD()],
    [{ akce: 'nahrat', konec: 1 }, BAD_UPLOAD()],
    [{ akce: 'nahrat', cesta: 'C:\\a.txt', slozka: '/data', cast: [{ druh: 'poslednich', pocet: 1 }] }, BAD_UPLOAD()],
  ]
  for (const [body, sentence] of cases) {
    const dir = tempDir()
    try {
      const run = queue(() => true, manualClock(), dir)
      const text = (await run.q.request(body)).text
      assert.equal(text, sentence, JSON.stringify(body))
      assert.equal(run.sent.length, 0)
    } finally {
      fs.rmSync(dir, { recursive: true, force: true })
    }
  }
})

test('a blocked download names the extension and an apk adds the install line', async () => {
  const dir = tempDir()
  try {
    const apk = queue(() => true, manualClock(), dir)
    const apkPending = apk.q.request({ akce: 'stahnout', cesta: '/data/local/tmp/clip.apk' })
    apk.q.onPhone({ type: 'device_result', id: apk.sent[0].id, blocked: true, binderUp: true })
    const apkText = (await apkPending).text
    assert.equal(apkText, withExt('.apk'))
    assert.equal(apkText.includes('.apk'), true)
    assert.equal(apkText.includes(APK_INSTALL()), true)

    const video = queue(() => true, manualClock(), dir)
    const videoPending = video.q.request({ akce: 'stahnout', cesta: '/data/local/tmp/clip.mp4' })
    video.q.onPhone({ type: 'device_result', id: video.sent[0].id, blocked: true, binderUp: true })
    const videoText = (await videoPending).text
    assert.equal(videoText, withExt('.mp4'))
    assert.equal(videoText.includes('.mp4'), true)
    assert.equal(videoText.includes(APK_INSTALL()), false)
  } finally {
    fs.rmSync(dir, { recursive: true, force: true })
  }
})

function INSTALLED() {
  return S.instalace.installed
}

function OPEN_FAILED() {
  return S.instalace.openFailed
}

function INSTALL_MISSING() {
  return S.instalace.missingFile
}

function INSTALL_REJECTED() {
  return S.instalace.rejected
}

function INSTALL_NEXT() {
  return S.instalace.rejectedNext
}

function INSTALL_SHIZUKU() {
  return S.instalace.noShizuku
}

function INSTALL_FIVE() {
  return timeoutText('instalace', 300)
}

function INSTALL_PATH() {
  return S.instalace.missingPath
}

function INSTALL_BAD() {
  return S.instalace.badParam
}

function INSTALL_UNREADABLE() {
  return S.instalace.unreadable
}

function apkFiles(dir, mode) {
  const file = path.join(dir, 'app.apk')
  return {
    file,
    statSync(target) {
      if (mode === 'missing' || path.resolve(target) !== file) {
        const err = new Error('missing')
        err.code = 'ENOENT'
        throw err
      }
      return {
        isFile: () => mode !== 'dir',
        isDirectory: () => mode === 'dir',
        size: 12,
      }
    },
    readFileSync() {
      return ''
    },
  }
}

test('instalace is a device action and its sentences are the product text', () => {
  assert.equal(deviceAction({ akce: 'instalace' }), 'instalace')
  assert.equal(deviceAction({ akce: 'Instalace' }), 'instalace')
  assert.equal(deviceAction({}), null)
  assert.equal(deviceSentences().instalace.limitSeconds, 300)
  const row = deviceSentences().instalace
  assert.equal(row.installed, 'App installed.')
  assert.equal(
    row.opened.replaceAll('{name}', 'Maps').replaceAll('{package}', 'com.google.android.apps.maps'),
    'App opened. Foreground app: Maps (com.google.android.apps.maps).',
  )
  assert.equal(row.openFailed, OPEN_FAILED())
  assert.equal(row.missingFile, INSTALL_MISSING())
  assert.equal(row.missingPath, INSTALL_PATH())
  assert.equal(row.badParam, INSTALL_BAD())
  assert.equal(row.isFolder, S.stahnout.isFolder)
  assert.equal(row.unreadable, INSTALL_UNREADABLE())
  assert.equal(row.noShizuku, INSTALL_SHIZUKU())
  assert.equal(row.noPhone, S.instalace.noPhone)
  assert.equal(timeoutText('instalace', 300), INSTALL_FIVE())
  const twenty = timeoutText('instalace', 20)
  assert.equal(twenty.includes('20 seconds'), true)
  assert.equal(twenty.includes('5 minutes'), false)
  assert.equal(packageFromBadging("package: name='ai.grokbuild.fixture'"), 'ai.grokbuild.fixture')
  assert.equal(packageFromBadging('not a dump'), '')
  assert.equal(sdkDirFromProperties('sdk.dir=C\\:\\\\Users\\\\Sdk\n'), 'C:\\Users\\Sdk')
})

test('instalace refuses a bad parameter, a folder, a missing file, a protected package and a missing aapt before any bytes', async () => {
  const dir = tempDir()
  const files = apkFiles(dir, 'file')
  const sent = []
  const q = createDeviceQueue({
    send(payload) {
      sent.push(payload)
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files,
    runAapt: () => ({ started: true, stdout: "package: name='ai.grokbuild.fixture'" }),
  })
  const bad = [
    [{ akce: 'instalace' }, INSTALL_PATH()],
    [{ akce: 'instalace', text: 'x' }, INSTALL_BAD()],
    [{ akce: 'instalace', cesta: files.file, slozka: '/data' }, INSTALL_BAD()],
    [{ akce: 'instalace', cesta: files.file, ulozitDo: 'C:\\a' }, INSTALL_BAD()],
    [{ akce: 'instalace', cesta: files.file, strict: true }, INSTALL_BAD()],
    [{ akce: 'instalace', cesta: files.file, konec: 1 }, INSTALL_BAD()],
  ]
  for (const [body, sentence] of bad) {
    const text = (await q.request(body)).text
    assert.equal(text, sentence, JSON.stringify(body))
  }
  assert.equal(sent.length, 0)

  const folderFiles = apkFiles(dir, 'dir')
  const folder = createDeviceQueue({
    send() {
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files: folderFiles,
    runAapt: () => ({ started: true, stdout: '' }),
  })
  assert.equal((await folder.request({ akce: 'instalace', cesta: folderFiles.file })).text, S.instalace.isFolder)

  const missingFiles = apkFiles(dir, 'missing')
  const missing = createDeviceQueue({
    send() {
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files: missingFiles,
    runAapt: () => ({ started: true, stdout: '' }),
  })
  assert.equal((await missing.request({ akce: 'instalace', cesta: missingFiles.file })).text, INSTALL_MISSING())

  const grok = createDeviceQueue({
    send(payload) {
      sent.push(payload)
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files,
    runAapt: () => ({ started: true, stdout: "package: name='ai.grokbuild.phone'" }),
  })
  assert.equal(
    (await grok.request({ akce: 'instalace', cesta: files.file })).text,
    S.prikaz.lockGrokInstall,
  )
  const shizuku = createDeviceQueue({
    send() {
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files,
    runAapt: () => ({ started: true, stdout: "package: name='moe.shizuku.privileged.api'" }),
  })
  assert.equal(
    (await shizuku.request({ akce: 'instalace', cesta: files.file })).text,
    S.prikaz.lockShizukuInstall,
  )
  const dead = createDeviceQueue({
    send() {
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files,
    runAapt: () => ({ started: false, stdout: '' }),
  })
  assert.equal((await dead.request({ akce: 'instalace', cesta: files.file })).text, INSTALL_UNREADABLE())
  assert.equal(sent.length, 0)
  assert.equal(installRefusal({ akce: 'instalace', cesta: 'x', text: 'no' }), INSTALL_BAD())
})

test('instalace reply uses phone flags and the payload carries the package without sentences', async () => {
  const dir = tempDir()
  const files = apkFiles(dir, 'file')
  const sent = []
  const q = createDeviceQueue({
    send(payload) {
      sent.push(payload)
      return true
    },
    schedule() {
      return 0
    },
    clear() {},
    outputDir: dir,
    files,
    runAapt: () => ({ started: true, stdout: "package: name='ai.grokbuild.fixture'" }),
  })
  const pending = q.request({ akce: 'instalace', cesta: files.file, otevrit: true, zkouskaCekatSekund: 305 })
  const payload = sent[0]
  assert.equal(payload.akce, 'instalace')
  assert.equal(payload.sentences, undefined)
  assert.equal(payload.packageId, 'ai.grokbuild.fixture')
  assert.equal(payload.otevrit, true)
  assert.equal(payload.velikost, 12)
  assert.equal(payload.zkouskaCekatSekund, 305)
  assert.equal(payload.jmeno, `grokbuild-phone-agent-${payload.id}.apk`)
  assert.equal(q.uploadPath(payload.id).path, files.file)
  assert.equal(q.uploadPath(payload.id).akce, 'instalace')

  const opened = installReply({
    exitCode: 0,
    pathOk: true,
    packageId: 'ai.grokbuild.fixture',
    otevrit: true,
    foregroundPkg: 'ai.grokbuild.fixture',
    foregroundName: 'Fixture',
    limitSeconds: 300,
  })
  assert.equal(opened, `${INSTALLED()}\nai.grokbuild.fixture\nApp opened. Foreground app: Fixture (ai.grokbuild.fixture).`)

  const closed = installReply({
    exitCode: 0,
    pathOk: true,
    packageId: 'ai.grokbuild.fixture',
    otevrit: false,
    foregroundPkg: 'ai.grokbuild.fixture',
    foregroundName: 'Fixture',
  })
  assert.equal(closed, `${INSTALLED()}\nai.grokbuild.fixture`)
  assert.equal(closed.includes('opened'), false)

  const missed = installReply({
    exitCode: 0,
    pathOk: true,
    packageId: 'ai.grokbuild.fixture',
    otevrit: true,
    foregroundPkg: 'com.android.settings',
    foregroundName: 'Settings',
  })
  assert.equal(missed, `${INSTALLED()}\nai.grokbuild.fixture\n${OPEN_FAILED()}`)

  const sameName = installReply({
    exitCode: 0,
    pathOk: true,
    packageId: 'ai.grokbuild.fixture',
    otevrit: true,
    foregroundPkg: 'ai.grokbuild.fixture',
    foregroundName: 'ai.grokbuild.fixture',
  })
  assert.equal(sameName.endsWith(OPEN_FAILED()), true)

  assert.equal(installReply({ binderUp: false, limitSeconds: 300 }), INSTALL_SHIZUKU())
  assert.equal(installReply({ timedOut: true, limitSeconds: 300 }), INSTALL_FIVE())
  assert.equal(installReply({ timedOut: true, limitSeconds: 300 }).includes(INSTALLED()), false)

  const phone = 'Failure [INSTALL_PARSE_FAILED_NOT_APK]'
  const rejected = installReply({
    exitCode: 1,
    stderr: phone,
    packageId: '',
    outputDir: dir,
    id: '9',
  })
  assert.equal(rejected, `${INSTALL_REJECTED()}\n${phone}\n${INSTALL_NEXT()}`)

  const emptyPhone = installReply({ exitCode: 1, stderr: '   ', stdout: '', outputDir: dir, id: '8' })
  assert.equal(emptyPhone, `${INSTALL_REJECTED()}\n${INSTALL_NEXT()}`)
  assert.equal(emptyPhone.includes('\n\n'), false)

  const long = 'E'.repeat(OUTPUT_BEGINNING_BYTES + 40)
  const cut = installReply({
    exitCode: 1,
    stderr: long,
    outputDir: dir,
    id: '7',
  })
  assert.equal(cut.startsWith(INSTALL_REJECTED()), true)
  assert.equal(cut.includes('Output was truncated.'), true)
  assert.equal(cut.endsWith(INSTALL_NEXT()), true)
  assert.equal(fs.existsSync(path.join(dir, '7.txt')), true)

  q.onPhone({
    type: 'device_result',
    id: payload.id,
    binderUp: false,
  })
  assert.equal((await pending).text, INSTALL_SHIZUKU())
  fs.rmSync(dir, { recursive: true, force: true })
})

test('resolveAapt picks the highest build-tools directory', () => {
  const root = tempDir()
  const tools = path.join(root, 'build-tools')
  fs.mkdirSync(path.join(tools, '36.0.0'), { recursive: true })
  fs.mkdirSync(path.join(tools, '37.0.0'), { recursive: true })
  fs.writeFileSync(path.join(tools, '36.0.0', 'aapt.exe'), '')
  fs.writeFileSync(path.join(tools, '37.0.0', 'aapt.exe'), '')
  assert.equal(resolveAapt(root).endsWith(path.join('37.0.0', 'aapt.exe')), true)
  assert.equal(resolveAapt(path.join(root, 'missing')), '')
  const prepared = prepareInstall(
    { akce: 'instalace', cesta: path.join(root, 'app.apk') },
    {
      files: apkFiles(root, 'missing'),
      runAapt: () => ({ started: true, stdout: '' }),
    },
  )
  assert.equal(prepared.error, INSTALL_MISSING())
  fs.rmSync(root, { recursive: true, force: true })
})

test('screen actions use the product sentences, the 30 and 10 second limits, and refuse before the phone', async () => {
  for (const akce of ['prvky', 'klepnout', 'psat', 'klavesa', 'gesto', 'cekat']) {
    assert.equal(deviceAction({ akce }), akce)
    assert.equal(isOvladani(akce), true)
  }
  assert.equal(deviceAction({}), null)
  assert.equal(deviceSentences().prvky.limitSeconds, 30)
  assert.equal(deviceSentences().cekat.limitSeconds, 10)
  assert.equal(knownKey('Back'), 'zpet')
  assert.equal(knownKey('Home'), 'domu')
  assert.equal(knownKey('Overview'), 'prehled')
  assert.equal(knownKey('Enter'), 'enter')
  assert.equal(knownKey('zpet'), 'zpet')
  assert.equal(knownKey('Esc'), null)
  assert.equal(knownGesture('up'), 'nahoru')
  assert.equal(knownGesture('down'), 'dolu')
  assert.equal(knownGesture('left'), 'doleva')
  assert.equal(knownGesture('right'), 'doprava')
  assert.equal(knownGesture('drag'), 'misto')
  assert.equal(knownGesture('dolu'), 'dolu')
  assert.equal(knownGesture('sideways'), null)
  assert.equal(
    deviceSentences().ovladani.running.replaceAll('{limit}', formatLimit(10)),
    'Screen control is running. Limit: 10 seconds.',
  )
  assert.equal(timeoutText('prvky', 30), 'Screen control timed out. The limit was 30 seconds. Try again with a longer timeout.')
  const twenty = timeoutText('prvky', 20)
  assert.equal(twenty.includes('20 seconds'), true)
  assert.equal(twenty.includes('30 seconds'), false)
  assert.equal(timeoutText('cekat', 10), S.cekat.timeout.replaceAll('{limit}', '10 seconds'))
  const three = timeoutText('cekat', 3)
  assert.equal(three.includes('3 seconds'), true)
  assert.equal(three.includes('10 seconds'), false)
  assert.equal(formatLimit(10).includes('minute'), false)

  const sent = []
  const q = createDeviceQueue({
    send(payload) {
      sent.push(payload)
      return true
    },
    schedule() {
      return 1
    },
    clear() {},
  })
  const refused = [
    [{ akce: 'klepnout' }, S.klepnout.needsOne],
    [{ akce: 'klepnout', text: 'A', id: 'B' }, S.klepnout.oneWay],
    [{ akce: 'klepnout', text: 'A', cesta: 'x' }, S.klepnout.badParam],
    [{ akce: 'psat', text: '  ' }, S.ovladani.emptyText],
    [{ akce: 'psat', text: 'A', id: 'x' }, S.psat.badParam],
    [{ akce: 'klavesa' }, S.klavesa.badParam],
    [{ akce: 'klavesa', klavesa: 'Esc' }, S.ovladani.unknownKey],
    [{ akce: 'gesto', gesto: 'sideways' }, S.ovladani.unknownGesture],
    [{ akce: 'gesto', gesto: 'misto' }, S.ovladani.needsEnds],
    [{ akce: 'gesto', gesto: 'drag' }, S.ovladani.needsEnds],
    [{ akce: 'gesto', gesto: 'up', text: 'x' }, S.gesto.badParam],
    [{ akce: 'cekat' }, S.cekat.needsText],
    [{ akce: 'cekat', text: 'A', id: 'x' }, S.cekat.badParam],
    [{ akce: 'prvky', text: 'A' }, S.prvky.badParam],
    [{ akce: 'prvky', cast: [{ druh: 'poslednich', pocet: 1 }, { druh: 'poslednich', pocet: 2 }] }, S.prikaz.twoParts],
  ]
  for (const [body, sentence] of refused) {
    assert.equal(ovladaniRefusal(body), sentence, JSON.stringify(body))
    assert.equal((await q.request(body)).text, sentence, JSON.stringify(body))
  }
  assert.equal(sent.length, 0)

  const pending = q.request({ akce: 'klepnout', text: 'Save' })
  assert.equal(sent.length, 1)
  assert.equal(sent[0].akce, 'klepnout')
  assert.equal(sent[0].text, 'Save')
  assert.equal(sent[0].casSekund, 30)
  q.onPhone({ type: 'device_started', id: sent[0].id })
  q.onPhone({
    type: 'device_result',
    id: sent[0].id,
    binderUp: true,
    xmlRead: true,
    reason: 'tap',
    name: 'Fixture',
    pkg: 'ai.grokbuild.fixture',
  })
  const tapped = (await pending).text
  assert.equal(tapped.startsWith(S.ovladani.tapped), true)
  assert.equal(tapped.includes('Foreground app: Fixture (ai.grokbuild.fixture).'), true)

  assert.equal(
    ovladaniReply({ akce: 'prvky', binderUp: false }),
    S.prvky.noShizuku,
  )
  assert.equal(
    ovladaniReply({ akce: 'klepnout', xmlRead: false }),
    S.ovladani.controlOff,
  )
  assert.equal(
    ovladaniReply({ akce: 'prvky', reason: 'empty', xmlRead: true, name: 'Maps', pkg: 'com.google.android.apps.maps' }),
    'No controllable elements on screen. Foreground app: Maps (com.google.android.apps.maps).',
  )
  assert.equal(ovladaniReply({ akce: 'psat', reason: 'nowhere', xmlRead: true }), S.ovladani.nowhere)
  assert.equal(ovladaniReply({ akce: 'psat', reason: 'mismatch', xmlRead: true }), S.ovladani.notWritten)
  assert.equal(ovladaniReply({ akce: 'klepnout', locked: true }), S.ovladani.locked)
  assert.equal(ovladaniReply({ akce: 'klepnout', reason: 'offscreen', xmlRead: true }), S.ovladani.offscreen)
  assert.equal(ovladaniReply({ akce: 'klepnout', reason: 'badPlace' }), S.ovladani.badPlace)
  assert.equal(ovladaniReply({ akce: 'klepnout', reason: 'shade' }), S.ovladani.shade)
  const other = ovladaniReply({
    akce: 'klepnout',
    wrongApp: true,
    name: 'Fixture',
    pkg: 'ai.grokbuild.fixture',
  })
  assert.equal(other.includes(S.ovladani.wrongApp), true)
  assert.equal(other.includes('Fixture (ai.grokbuild.fixture)'), true)
  assert.equal(other.includes(S.ovladani.wrongAppNext), true)
  const many = ovladaniReply({
    akce: 'klepnout',
    reason: 'ambiguous',
    xmlRead: true,
    lines: ['1. text=Done | popis= | id=a | misto=1,2-3,4', '2. text=Done | popis= | id=b | misto=5,6-7,8'],
  })
  assert.equal(many.startsWith(S.ovladani.ambiguous), true)
  assert.equal(many.includes('id=a'), true)
  assert.equal(many.includes('id=b'), true)
  const typed = ovladaniReply({
    akce: 'psat',
    reason: 'typed',
    xmlRead: true,
    fieldText: 'Hello world',
    name: 'Fixture',
    pkg: 'ai.grokbuild.fixture',
  })
  assert.equal(typed.startsWith(S.ovladani.written), true)
  assert.equal(typed.includes(S.ovladani.fieldNow.replaceAll('{text}', 'Hello world')), true)
  const occupied = ovladaniReply({ akce: 'psat', reason: 'occupied', xmlRead: true, fieldText: 'after tap' })
  assert.equal(occupied, S.ovladani.occupied.replaceAll('{text}', 'after tap'))
  assert.equal(occupied.includes('Tap the field'), false)
  assert.equal(occupied.includes('appended'), false)
  const partial = ovladaniReply({ akce: 'klepnout', reason: 'partial', xmlRead: true, fieldText: 'Save' })
  assert.equal(partial, S.ovladani.partial.replaceAll('{text}', 'Save'))
  const fragment = ovladaniReply({ akce: 'cekat', reason: 'fragment', xmlRead: true, fieldText: 'after tap second' })
  assert.equal(fragment, S.ovladani.fragment.replaceAll('{text}', 'after tap second'))
  assert.equal(fragment.includes('longer timeout'), false)
  const sameTap = ovladaniReply({
    akce: 'klepnout',
    reason: 'tap',
    unchanged: true,
    xmlRead: true,
    name: 'Fixture',
    pkg: 'ai.grokbuild.fixture',
  })
  assert.equal(sameTap.startsWith(S.ovladani.tapped), true)
  assert.equal(sameTap.includes(S.ovladani.unchanged), true)
  const missing = ovladaniReply({
    akce: 'klepnout',
    reason: 'missing',
    xmlRead: true,
    name: 'Grok Build',
    pkg: 'ai.grokbuild.phone',
  })
  assert.equal(missing.startsWith(S.ovladani.missing), true)
  assert.equal(missing.includes('Foreground app: Grok Build (ai.grokbuild.phone).'), true)
  assert.equal(
    ovladaniReply({ akce: 'prvky', reason: 'shadeClosed', xmlRead: true }),
    S.ovladani.shadeClosed,
  )
  const key = ovladaniReply({ akce: 'klavesa', reason: 'key', xmlRead: true, name: 'Launcher', pkg: 'com.android.launcher' })
  assert.equal(key.startsWith(S.ovladani.key), true)
  assert.equal(key.includes('Launcher'), true)
  const gesture = ovladaniReply({ akce: 'gesto', reason: 'gesture', xmlRead: true, name: 'Fixture', pkg: 'ai.grokbuild.fixture' })
  assert.equal(gesture.startsWith(S.ovladani.gesture), true)
  assert.equal(ovladaniReply({ akce: 'cekat', reason: 'found', xmlRead: true }), S.ovladani.waiting)
  const timed = ovladaniReply({ akce: 'prvky', timedOut: true, reason: 'tap', limitSeconds: 30 })
  assert.equal(timed, timeoutText('prvky', 30))
  assert.equal(timed.includes(S.ovladani.tapped), false)
  assert.equal(timed.includes(S.ovladani.gesture), false)
  const shadeList = ovladaniReply({
    akce: 'prvky',
    reason: 'list',
    shade: true,
    xmlRead: true,
    lines: ['1. text=A | popis= | id= | misto=0,0-1,1'],
  })
  assert.equal(shadeList.includes(S.ovladani.shadeLine), true)
  assert.equal(shadeList.includes('Pass -IncludeNotificationShade'), false)

  const dir = tempDir()
  const long = `1. text=${'§'.repeat(9000)} | popis= | id= | misto=0,0-1,1`
  const cut = ovladaniReply({
    akce: 'prvky',
    reason: 'list',
    xmlRead: true,
    lines: [long],
    id: 'tree',
    outputDir: dir,
  })
  const truncated = S.prikaz.truncated
  assert.equal(cut.includes(truncated), true)
  assert.equal(cut.startsWith('1. text='), true)
  const file = cut.slice(cut.indexOf(truncated) + truncated.length).trim()
  const saved = fs.readFileSync(file, 'utf8')
  assert.equal(saved.includes('§'.repeat(9000)), true)
  const head = cut.slice(0, cut.indexOf(truncated)).trimEnd()
  assert.equal(Buffer.byteLength(head, 'utf8') <= 8192, true)
  assert.equal(saved.startsWith(head), true)

  const dest = path.join(dir, 'elements.txt')
  const row = '1. text=Save | popis= | id= | misto=0,0-1,1'
  const stored = ovladaniReply({
    akce: 'prvky',
    reason: 'list',
    xmlRead: true,
    lines: [row],
    ulozitDo: dest,
  })
  assert.equal(stored.includes(S.prikaz.saved), true)
  assert.equal(fs.readFileSync(dest, 'utf8').includes('text=Save'), true)
  fs.rmSync(dir, { recursive: true, force: true })
})
