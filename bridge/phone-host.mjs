/** Tailscale IPv6 of this PC (fd7a:). Empty when the command returned none. Not a public 2a00: address. */
export function tailscaleIp6(text) {
  for (const line of String(text ?? '').split(/\r?\n/)) {
    const item = line.trim()
    if (item.startsWith('fd7a:')) return item
  }
  return ''
}
