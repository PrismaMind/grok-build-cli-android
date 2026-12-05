import { pathToFileURL } from 'node:url'

/**
 * grok.exe processes a bridge restart may kill.
 * Only direct children of the node listening on that port. A host child is not one of them.
 */
export function listenerScriptMatches(commandLine, scriptName) {
  const line = String(commandLine || '')
  const script = String(scriptName || '').toLowerCase()
  if (!script || !/node(\.exe)?/i.test(line)) return false
  return line.toLowerCase().includes(script)
}

export function grokPidsToKill({ listenerPid, processes } = {}) {
  const parent = Number(listenerPid)
  if (!Number.isFinite(parent)) return []
  return (Array.isArray(processes) ? processes : [])
    .filter((row) => Number(row?.parentPid) === parent && String(row?.name || '').toLowerCase() === 'grok.exe')
    .map((row) => Number(row.pid))
    .filter((pid) => Number.isFinite(pid))
}

const isCli = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href
if (isCli && process.argv[2] === '--match') {
  process.exit(listenerScriptMatches(process.argv[3], process.argv[4]) ? 0 : 1)
}
