/** One JSON object per line on 127.0.0.1:8788. */
export const HOST_PROTOCOL = 1

export function encodeFrame(value) {
  return `${JSON.stringify(value)}\n`
}

export function createFrameParser(onFrame) {
  let buf = ''
  return (chunk) => {
    buf += String(chunk)
    let nl = buf.indexOf('\n')
    while (nl >= 0) {
      const line = buf.slice(0, nl).trim()
      buf = buf.slice(nl + 1)
      if (line) onFrame(JSON.parse(line))
      nl = buf.indexOf('\n')
    }
  }
}

export function commandFrame(id, op, fields = {}) {
  return { id, op, ...fields }
}

export function okFrame(id, result) {
  return { id, ok: true, result: result ?? null }
}

export function errorFrame(id, error) {
  return { id, ok: false, error: String(error || 'error') }
}

export function eventFrame(msg) {
  return { event: 'phone', msg }
}

export function isStatus(result) {
  return result?.protocol === HOST_PROTOCOL && result?.op === 'status'
}
