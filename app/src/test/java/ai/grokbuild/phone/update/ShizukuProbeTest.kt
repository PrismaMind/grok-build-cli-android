package ai.grokbuild.phone.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuProbeTest {
    @Test
    fun readyOnlyWhenBinderAndPermissionAreBothThere() {
        assertEquals(
            "version=0.1.58 code=59 ping=true permitted=true ready=true exec=true",
            shizukuProbeText("0.1.58", 59, ping = true, permitted = true, exec = true),
        )
        assertEquals(
            "version=0.1.58 code=59 ping=false permitted=true ready=false exec=false",
            shizukuProbeText("0.1.58", 59, ping = false, permitted = true, exec = false),
        )
    }

    @Test
    fun asksShizukuOnlyWhenTheBinderIsUpAndTheAllowListSaysNo() {
        assertTrue(shouldAskShizuku(ping = true, permitted = false, permanentlyDenied = false))
        assertFalse(shouldAskShizuku(ping = true, permitted = true, permanentlyDenied = false))
        assertFalse(shouldAskShizuku(ping = false, permitted = false, permanentlyDenied = false))
        assertFalse(shouldAskShizuku(ping = true, permitted = false, permanentlyDenied = true))
    }
}
