import fs from 'node:fs'
import { nextRestartStep, restartReady } from './restart.mjs'

const input = JSON.parse(fs.readFileSync(process.argv[2], 'utf8'))
const pending = input.pending !== false
const force = input.force === true
const rawBusy = input.busyCount
const knownBusy = rawBusy != null && rawBusy !== '' && Number.isFinite(Number(rawBusy))
if (input.healthUp !== false && !knownBusy) {
  process.stdout.write(JSON.stringify({ action: 'wait', readyAt: null, phase: 'waiting' }))
  process.exit(0)
}
const busyCount = knownBusy ? Number(rawBusy) : 0
const step = nextRestartStep({
  pending,
  ready: restartReady({ pending: true, force: false, busyCount }),
  force,
  readyAt: input.readyAt ?? null,
  now: input.now,
  startedAt: input.startedAt,
  healthUp: input.healthUp !== false,
  portFree: input.portFree === true,
})
process.stdout.write(JSON.stringify(step))
