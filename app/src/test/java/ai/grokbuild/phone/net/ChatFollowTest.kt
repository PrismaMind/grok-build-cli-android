package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFollowTest {
    @Test
    fun readingHistoryDoesNotCountAsTheEnd() {
        assertFalse(chatIsAtEnd(totalItems = 20, lastVisibleIndex = 4, lastVisibleBottom = 800, viewportEnd = 900))
        assertTrue(chatIsAtEnd(totalItems = 20, lastVisibleIndex = 19, lastVisibleBottom = 880, viewportEnd = 900))
        assertTrue(chatIsAtEnd(totalItems = 0, lastVisibleIndex = null, lastVisibleBottom = 0, viewportEnd = 900))
    }

    @Test
    fun ownScrollKeepsThePlaceAndReachingTheEndFollowsAgain() {
        assertFalse(nextChatStick(atEnd = false, scrolling = true, programmatic = false, stick = true))
        assertTrue(nextChatStick(atEnd = false, scrolling = true, programmatic = true, stick = true))
        assertTrue(nextChatStick(atEnd = true, scrolling = false, programmatic = false, stick = false))
        assertFalse(nextChatStick(atEnd = false, scrolling = false, programmatic = false, stick = false))
    }

    @Test
    fun statusRowIsTheLastScrollTarget() {
        assertEquals(4, chatScrollTarget(chatSize = 4, showStatusRow = true))
        assertEquals(3, chatScrollTarget(chatSize = 4, showStatusRow = false))
        assertEquals(-1, chatScrollTarget(chatSize = 0, showStatusRow = false))
    }
}
