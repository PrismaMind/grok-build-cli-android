/** A desktop TUI on the shared leader can take a phone prompt. An embedded TUI cannot. */

function sessionRows(list) {
  if (Array.isArray(list)) return list
  if (Array.isArray(list?.sessions)) return list.sessions
  if (Array.isArray(list?.result?.sessions)) return list.result.sessions
  return []
}

export function sessionIsResident(list, sessionId) {
  const id = String(sessionId || '')
  if (!id) return false
  return sessionRows(list).some((row) => String(row?.sessionId || '') === id && row?.resident === true)
}

export function desktopWindowFlags(active, resident) {
  const held = Boolean(active)
  const leaderShared = held && resident === true
  return {
    otherWindow: held && !leaderShared,
    leaderShared,
  }
}

/** phone: this bridge's own agent. leader: client of the shared leader. refuse: embedded TUI. */
export function promptDrive({ active = false, resident = false, leaderBound = false } = {}) {
  if (leaderBound) return 'leader'
  if (!active) return 'phone'
  if (resident) return 'leader'
  return 'refuse'
}
