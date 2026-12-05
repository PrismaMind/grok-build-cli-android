package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RewindGestureTest {
    @Test
    fun methodNotFoundHidesTheGestureAndAnyOtherAnswerShowsIt() {
        val hidden = rewindGesture(-32601)
        assertFalse(hidden.show)
        assertEquals("", hidden.label)
        assertEquals("", hidden.dialog)
        val shown = rewindGesture(null)
        assertTrue(shown.show)
        assertEquals("Rewind conversation here", shown.label)
        assertEquals(REWIND_FILES_STAY, shown.dialog)
        assertTrue(shown.dialog.contains("files on disk will stay untouched", ignoreCase = true))
        val other = rewindGesture(-32602)
        assertTrue(other.show)
        assertEquals(REWIND_FILES_STAY, other.dialog)
        println("assert pass -32601 hides Rewind conversation here")
        println("assert pass no answer shows Rewind conversation here")
        println("assert pass dialog files on disk stay untouched")
    }

    @Test
    fun rewindCallStaysInTheFamilyAndOlderGesturesStay() {
        val call = rewindCall("sess-1")
        assertTrue(call.method.startsWith("rewind/"))
        assertEquals("sess-1", call.sessionId)
        assertFalse(call.isRewindPrompt())
        assertFalse(call.method.contains("/rewind"))
        assertFalse(call.method.contains("/undo"))
        assertFalse(call.method.contains("prompt"))
        assertFalse(call.method.contains("--restore-code"))
        assertFalse(call.sessionId.contains("/rewind"))
        assertFalse(call.sessionId.contains("/undo"))
        val plan = chatOpenPlan()
        assertTrue(plan.resyncHttp)
        assertFalse(plan.sessionLoad)
        val tap = rowAction(RowGesture.Tap)
        assertTrue(tap.open)
        assertFalse(tap.rename)
        val longPress = rowAction(RowGesture.LongPress)
        assertTrue(longPress.select)
        assertFalse(longPress.rename)
        assertFalse(longPress.open)
        val delete = rowAction(RowGesture.Delete)
        assertTrue(delete.confirmDelete)
        assertFalse(delete.remove)
        val swipe = rowAction(RowGesture.Swipe)
        assertFalse(swipe.remove)
        assertFalse(swipe.open)
        val fork = forkMenu(-32601)
        assertFalse(fork.show)
        assertEquals("", fork.label)
        println("assert pass rewind method is not a prompt")
        println("assert pass chatOpenPlan resyncHttp sessionLoad false")
        println("assert pass long press rename delete asks swipe removes nothing")
        println("assert pass -32601 hides Odbočit")
    }
}
