package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionDraftTest {
    @Test
    fun eachSessionKeepsItsOwnUnsentText() {
        var drafts = emptyMap<String, String>()
        drafts = storeSessionDraft(drafts, "a", "text pro A")
        drafts = storeSessionDraft(drafts, "b", "text pro B")
        assertEquals("text pro A", sessionDraft(drafts, "a"))
        assertEquals("text pro B", sessionDraft(drafts, "b"))
        drafts = storeSessionDraft(drafts, "a", "upravené A")
        assertEquals("upravené A", sessionDraft(drafts, "a"))
        assertEquals("text pro B", sessionDraft(drafts, "b"))
    }

    @Test
    fun sendingClearsOnlyThatSession() {
        var drafts = storeSessionDraft(emptyMap(), "a", "odešli")
        drafts = storeSessionDraft(drafts, "b", "nech")
        drafts = storeSessionDraft(drafts, "a", "")
        assertEquals("", sessionDraft(drafts, "a"))
        assertEquals("nech", sessionDraft(drafts, "b"))
    }

    @Test
    fun blankSessionDoesNotEraseOthers() {
        val drafts = storeSessionDraft(mapOf("a" to "zůstane"), "  ", "cizí")
        assertEquals("zůstane", sessionDraft(drafts, "a"))
    }

    @Test
    fun roundTripKeepsSpacesAndDropsTheOldestPastTheLimit() {
        var drafts = emptyMap<String, String>()
        drafts = storeSessionDraft(drafts, "a", "  mezery  ")
        val restored = decodeSessionDrafts(encodeSessionDrafts(drafts))
        assertEquals("  mezery  ", sessionDraft(restored, "a"))
        drafts = restored
        for (n in 1..SESSION_DRAFT_LIMIT) {
            drafts = storeSessionDraft(drafts, "s$n", "t$n")
        }
        assertEquals("", sessionDraft(drafts, "a"))
        assertEquals("t1", sessionDraft(drafts, "s1"))
        assertEquals("t$SESSION_DRAFT_LIMIT", sessionDraft(drafts, "s$SESSION_DRAFT_LIMIT"))
        assertEquals(SESSION_DRAFT_LIMIT, drafts.size)
    }

    @Test
    fun brokenStoreOpensEmpty() {
        assertEquals(emptyMap<String, String>(), decodeSessionDrafts(null))
        assertEquals(emptyMap<String, String>(), decodeSessionDrafts("{"))
    }
}
