package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanModeTest {
    @Test
    fun entryShowsOnlyKeysThatArePresent() {
        val full = planEntryLine(
            JSONObject("""{"content":"Ship the screen","priority":"high","status":"pending","extra":"no"}"""),
        )
        assertTrue(full.contains("Ship the screen"))
        assertTrue(full.contains("high"))
        assertTrue(full.contains("pending"))
        assertFalse(full.contains("extra"))
        val missing = planEntryLine(JSONObject("""{"content":"Jen text","status":"done"}"""))
        assertTrue(missing.contains("Jen text"))
        assertTrue(missing.contains("done"))
        assertFalse(missing.contains("priority"))
        assertEquals("", planEntryLine(JSONObject("""{"priority":""}""")))
    }

    @Test
    fun planViewShowsStateAwaitingAndTheEntry() {
        val plan = JSONArray().put(
            JSONObject("""{"content":"Ship the screen","priority":"high","status":"pending"}"""),
        )
        val mode = JSONObject(
            """{"state":"Inactive","awaiting_plan_approval":false,"pending_exit_reminder":true,"reminder_count":4,"was_previously_active":true}""",
        )
        val view = planView(plan, mode)
        assertEquals(listOf("Ship the screen · priority high · status pending"), view.lines)
        assertTrue(view.state.contains("Inactive"))
        assertTrue(view.state.contains("not awaiting approval"))
        assertFalse(view.state.contains("pending_exit_reminder"))
        assertFalse(view.state.contains("reminder_count"))
        assertFalse(view.awaiting)
        assertFalse(planCardVisible(emptyList(), view.state, view.awaiting))
        assertTrue(planCardVisible(view.lines, view.state, view.awaiting))
        val waiting = planStateLine(JSONObject("""{"state":"Active","awaiting_plan_approval":true}"""))
        assertTrue(planCardVisible(emptyList(), waiting, true))
        assertTrue(planCardVisible(emptyList(), "Active · not awaiting approval", false))
        assertFalse(planCardVisible(emptyList(), "", false))
        assertTrue(waiting.contains("Active"))
        assertTrue(waiting.contains("awaiting approval"))
    }

    @Test
    fun planUpdateStaysOffTheChatList() {
        val items = mutableListOf<ChatItem>(ChatItem.Assistant("hotovo"))
        val first = JSONObject(
            """{"sessionUpdate":"plan","entries":[{"content":"Ship the screen","status":"pending"}]}""",
        )
        applyAcpUpdate(items, first)
        val second = JSONObject(
            """{"sessionUpdate":"plan","entries":[{"content":"Ship the screen","status":"done"}]}""",
        )
        applyAcpUpdate(items, second)
        assertEquals(1, items.size)
        assertTrue(items.single() is ChatItem.Assistant)
        val row = JSONObject()
            .put("kind", "plan")
            .put("entries", JSONArray().put(JSONObject().put("content", "Ship the screen")))
        assertNull(historyItem(row))
        assertEquals(
            listOf("Ship the screen · status done"),
            planView(second.optJSONArray("entries"), null).lines,
        )
    }

    @Test
    fun approvalAnswersTheExtRequestAndADismissedBoxStaysHidden() {
        assertNull(planControls(false))
        assertEquals("uprav nadpis", planNoteText("  uprav nadpis "))
        assertNull(planNoteText("   "))
        val approve = planChoiceMessage("sid", "7", "approved", null)
        assertEquals("plan_choice", approve!!.getString("type"))
        assertEquals("sid", approve.getString("sessionId"))
        assertEquals("7", approve.getString("acpId"))
        assertEquals("approved", approve.getString("outcome"))
        assertFalse(approve.has("feedback"))
        val abandon = planChoiceMessage("sid", "7", "abandoned", "ne")
        assertEquals("abandoned", abandon!!.getString("outcome"))
        assertFalse(abandon.has("feedback"))
        val revise = planChoiceMessage("sid", "7", "cancelled", "  uprav nadpis ")
        assertEquals("cancelled", revise!!.getString("outcome"))
        assertEquals("uprav nadpis", revise.getString("feedback"))
        assertNull(planChoiceMessage("sid", "7", "cancelled", "  "))
        assertNull(planChoiceMessage("sid", "", "approved", null))
        for (msg in listOf(approve, abandon, revise)) {
            assertFalse(msg.toString().contains("exit_plan_mode"))
            assertFalse(msg.toString().contains("enter_plan_mode"))
            assertFalse(msg.toString().contains("session/load"))
            assertFalse(msg.getString("type") == "prompt")
        }
        assertTrue(planBoxVisible(fileAwaiting = true, held = false, live = false))
        assertFalse(planBoxVisible(fileAwaiting = true, held = true, live = false))
        assertTrue(planBoxVisible(fileAwaiting = true, held = true, live = true))
        assertFalse(planBoxVisible(fileAwaiting = false, held = false, live = false))
        assertEquals("Active · not awaiting approval", planStateSettled("Active · awaiting approval"))
        val held = holdPlanBox(emptySet(), "sid")
        assertTrue("sid" in held)
        assertFalse("sid" in releasePlanBox(held, "sid"))
        assertEquals(setOf("sid"), decodePlanHolds(encodePlanHolds(held)))
    }

    @Test
    fun planSlashStaysAHint() {
        assertNull(planSlashSend("/plan"))
        assertNull(planSlashSend("/rewind"))
        assertNull(planSlashSend("/undo"))
        assertEquals("/stop", planSlashSend("/stop"))
        println("assert pass /rewind and /undo do not send")
    }
}
