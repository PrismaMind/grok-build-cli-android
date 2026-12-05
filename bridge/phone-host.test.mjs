import assert from 'node:assert/strict'
import test from 'node:test'
import { tailscaleIp6 } from './phone-host.mjs'

test('tailscale ipv6 is the fd7a line', () => {
  assert.equal(tailscaleIp6('fd7a:115c:a1e0::1\n'), 'fd7a:115c:a1e0::1')
  assert.equal(tailscaleIp6('2a00:102b:4000:141::1\n'), '')
  assert.equal(tailscaleIp6(''), '')
})
