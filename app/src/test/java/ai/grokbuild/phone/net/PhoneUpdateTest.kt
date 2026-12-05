package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneUpdateTest {
    @Test
    fun buttonShowsOnlyWhenTheDropIsNewer() {
        val newer = updateOffer(40, "0.1.39", true, 41, "0.1.40", "")
        assertTrue(newer.newer)
        assertTrue(newer.notice.contains("0.1.40"))
        val same = updateOffer(40, "0.1.39", true, 40, "0.1.39", "")
        assertFalse(same.newer)
        assertEquals("Version 0.1.39 is up to date.", same.notice)
        val older = updateOffer(40, "0.1.39", true, 39, "0.1.38", "")
        assertFalse(older.newer)
        val missing = updateOffer(40, "0.1.39", false, 0, "", "missing latest.json")
        assertFalse(missing.newer)
        assertEquals("missing latest.json", missing.notice)
        println("assert pass Update only when versionCode is higher")
    }

    @Test
    fun progressDoesNotMoveBackwardsAndUploadCreeps() {
        assertEquals(0.32f, mergeUpdateFraction(-1f, 0.32f), 0.001f)
        assertEquals(0.5f, mergeUpdateFraction(0.5f, 0.32f), 0.001f)
        assertEquals(0.78f, mergeUpdateFraction(0.5f, 0.78f), 0.001f)
        assertEquals(0.32f, pushCreepFraction(0.32f, 0, 45), 0.001f)
        val mid = pushCreepFraction(0.32f, 45, 45)
        assertEquals(0.74f, mid, 0.001f)
        assertTrue(pushCreepFraction(0.32f, 10, 45) in 0.33f..0.73f)
    }
}
