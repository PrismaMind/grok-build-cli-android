/**
 * One restart decision for apply-bridge-restart.ps1.
 * Stdin is not used. The argument is a UTF-8 JSON file.
 */
import fs from 'node:fs'
import { nextRestartStep, restartObservation } from './restart.mjs'

const file = process.argv[2]
const input = JSON.parse(fs.readFileSync(file, 'utf8'))
const obs = restartObservation({
  health: input.health,
  requestText: input.requestText,
  portFree: input.portFree === true,
  workingCount: input.workingCount,
})
const step = nextRestartStep({
  pending: obs.pending,
  ready: obs.ready,
  force: obs.force,
  healthUp: obs.healthUp,
  portFree: obs.portFree,
  readyAt: input.readyAt ?? null,
  now: input.now,
  startedAt: input.startedAt,
})
process.stdout.write(JSON.stringify({ ...step, busyCount: obs.busyCount }))
