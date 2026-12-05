package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForkMenuTest {
    @Test
    fun methodNotFoundHidesTheItemAndAnyOtherAnswerShowsIt() {
        val hidden = forkMenu(-32601)
        assertFalse(hidden.show)
        assertEquals("", hidden.label)
        assertTrue(hidden.choices.isEmpty())
        val shown = forkMenu(null)
        assertTrue(shown.show)
        assertEquals("Fork", shown.label)
        assertEquals(2, shown.choices.size)
        assertEquals("same-tree", shown.choices[0].id)
        assertEquals("Same tree", shown.choices[0].label)
        assertEquals("worktree", shown.choices[1].id)
        assertEquals("Worktree", shown.choices[1].label)
        println("assert pass -32601 hides Fork")
        println("assert pass Fork same tree first worktree second")
    }

    @Test
    fun forkCallIsTheExtensionMethodAndRowGesturesStay() {
        val same = forkCall("sess-1", "same-tree")
        val tree = forkCall("sess-1", "worktree")
        assertEquals("x.ai/session/fork", same.method)
        assertEquals("x.ai/session/fork", tree.method)
        assertFalse(same.isPrompt())
        assertFalse(tree.isPrompt())
        assertFalse("${same.choice} ${tree.choice} ${same.sessionId}".contains("/fork"))
        assertFalse(same.method.contains("prompt"))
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
        println("assert pass x.ai/session/fork is not a prompt")
        println("assert pass chatOpenPlan resyncHttp sessionLoad false")
        println("assert pass long press rename delete asks swipe removes nothing")
    }
}
