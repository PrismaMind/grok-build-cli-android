package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneHostTest {
    private val ipv6 = "fd7a:115c:a1e0::1"

    @Test
    fun blankHostFallsBackToBuiltInHost() {
        assertEquals(ipv6, phoneHost(null, ipv6))
        assertEquals(ipv6, phoneHost("  ", ipv6))
        assertEquals("my-pc", phoneHost("my-pc", ipv6))
    }

    @Test
    fun ipv6LiteralIsBracketedInTheUrl() {
        assertEquals("[$ipv6]", hostInUrl(ipv6))
        assertEquals("[$ipv6]", hostInUrl("[$ipv6]"))
        assertEquals("100.64.0.10", hostInUrl("100.64.0.10"))
        assertEquals("my-pc", hostInUrl("my-pc"))
    }
}
