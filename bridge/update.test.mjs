import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import {
  installCommand,
  installDroppedApk,
  mergeInstallFraction,
  parseInstallTranscript,
  progressFromInstallLine,
  publicUpdateView,
  readUpdateManifest,
  resolveDropApk,
} from './update.mjs'

test('drop apk name stays inside the folder', () => {
  const dir = path.join(os.tmpdir(), 'grok-update-drop')
  assert.equal(path.basename(resolveDropApk(dir, 'grok-build-phone-0.1.39.apk')), 'grok-build-phone-0.1.39.apk')
  assert.equal(resolveDropApk(dir, '../secret.apk'), null)
  assert.equal(resolveDropApk(dir, 'C:\\outside\\app.apk'), null)
  assert.equal(resolveDropApk(dir, 'notes.txt'), null)
  console.log('assert pass drop apk name stays inside the folder')
})

test('manifest is public without a windows path', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-update-'))
  const apk = path.join(dir, 'grok-build-phone-0.1.39.apk')
  fs.writeFileSync(apk, 'apk-bytes')
  fs.writeFileSync(
    path.join(dir, 'latest.json'),
    JSON.stringify({
      package: 'ai.grokbuild.phone',
      versionCode: 40,
      versionName: '0.1.39',
      size: 9,
      sha256: 'abc',
      apkName: 'grok-build-phone-0.1.39.apk',
    }),
  )
  const manifest = await readUpdateManifest(dir)
  assert.equal(manifest.ok, true)
  assert.equal(manifest.versionCode, 40)
  const view = publicUpdateView(manifest)
  assert.equal(view.available, true)
  assert.equal(view.versionName, '0.1.39')
  assert.equal(JSON.stringify(view).includes('apkPath'), false)
  assert.equal(JSON.stringify(view).includes(':\\'), false)
  const missing = await readUpdateManifest(path.join(dir, 'nope'))
  assert.equal(missing.ok, false)
  console.log('assert pass manifest hides the windows path')
})

test('install command is tailscale adb and success needs tailscale serial', async () => {
  const cmd = installCommand('C:\\scripts\\custom-phone-install.ps1', 'C:\\drop\\app.apk', 'my-phone')
  assert.equal(cmd.file, 'pwsh')
  assert.equal(cmd.args.includes('-CellularOnly'), false)
  assert.equal(cmd.args.includes('my-phone'), true)
  assert.equal(cmd.args.at(-1), 'C:\\drop\\app.apk')
  const good = parseInstallTranscript(
    [
      'REMOTE_SESSION_OK serial=100.64.0.20:41261 policy=CellularOnly',
      'ADB_PUSH_DEST=/data/local/tmp/grok-build-phone-0.1.39.apk',
      'PM_INSTALL=Success',
    ].join('\n'),
    0,
  )
  assert.equal(good.ok, true)
  assert.equal(good.serial, '100.64.0.20:41261')
  const usb = parseInstallTranscript(
    'REMOTE_SESSION_OK serial=EXAMPLEUSB0001\nADB_PUSH_DEST=/data/local/tmp/a.apk\nPM_INSTALL=Success',
    0,
  )
  assert.equal(usb.ok, false)
  assert.equal(usb.error, 'adb did not finish on a Tailscale serial')
  const refused = parseInstallTranscript(
    'CELLULAR_PORT_TRY port=5555\ncellular connect failed for 100.64.0.20 ports=5555,46779',
    1,
  )
  assert.equal(refused.ok, false)
  assert.match(refused.error, /cellular connect failed for 100\.64\.0\.20/)
  const source = parseInstallTranscript(
    '\u001b[31;1mthrow "cellular connect failed for $resolvedIp ports=$tried"\u001b[0m',
    1,
  )
  assert.equal(source.ok, false)
  assert.equal(source.error, 'wireless debugging failed to connect')
  const sd = parseInstallTranscript(
    'REMOTE_SESSION_OK serial=100.64.0.20:5555\nADB_PUSH_DEST=/sdcard/Download/a.apk\nPM_INSTALL=Success',
    0,
  )
  assert.equal(sd.ok, false)
  console.log('assert pass install stays on tailscale adb and /data/local/tmp')
})

test('install lines advance the bar and do not move it backwards', () => {
  const steps = [
    'TAILSCALE_ADB serial=100.64.0.20:5555',
    'REMOTE_SESSION_OK serial=100.64.0.20:41261',
    'ADB_PUSH_DEST=/data/local/tmp/grok-build-phone-0.1.49.apk',
    'PM_INSTALL=Success',
  ].map(progressFromInstallLine)
  assert.deepEqual(steps.map((step) => step.phase), ['connect', 'push', 'install', 'launch'])
  assert.equal(steps[1].label, 'Uploading APK')
  assert.equal(steps[2].label, 'Installing package')
  assert.ok(steps[0].fraction < steps[1].fraction)
  assert.ok(steps[1].fraction < steps[2].fraction)
  assert.equal(mergeInstallFraction(0.6, 0.32), 0.6)
  assert.equal(mergeInstallFraction(0.32, 0.78), 0.78)
  assert.equal(progressFromInstallLine('something else'), null)
  console.log('assert pass install progress steps')
})

test('install uses the drop apk and does not spawn a real adb', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'grok-update-run-'))
  fs.writeFileSync(path.join(dir, 'app.apk'), 'bytes')
  fs.writeFileSync(
    path.join(dir, 'latest.json'),
    JSON.stringify({
      versionCode: 41,
      versionName: '0.1.40',
      size: 5,
      apkName: 'app.apk',
    }),
  )
  const script = path.join(dir, 'adb-push-install.ps1')
  fs.writeFileSync(script, '# stub')
  const calls = []
  const result = await installDroppedApk({
    dir,
    scriptPath: script,
    run: async (cmd) => {
      calls.push(cmd)
      return {
        code: 0,
        text: 'REMOTE_SESSION_OK serial=100.64.0.20:41261\nADB_PUSH_DEST=/data/local/tmp/app.apk\nPM_INSTALL=Success\n',
      }
    },
    launch: async (cmd) => {
      calls.push(cmd)
      return { code: 0, text: '' }
    },
  })
  assert.equal(result.ok, true)
  assert.equal(result.versionName, '0.1.40')
  assert.equal(result.launched, true)
  assert.equal(calls[0].args.includes('-CellularOnly'), false)
  assert.equal(calls[0].args.at(-1).endsWith(`${path.sep}app.apk`), true)
  assert.equal(calls[1].args.includes('am'), true)
  assert.equal(calls[1].args.includes('100.64.0.20:41261'), true)
  console.log('assert pass button install calls tailscale push then am start')
})
