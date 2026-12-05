package ai.grokbuild.phone.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionTest {
    private val mixed = JSONObject(
        """{"options":[{"optionId":"reject-once","name":"Reject once"},{"optionId":"allow-once","name":"Allow once"},{"optionId":"allow-always","name":"Allow always"}]}""",
    )

    @Test
    fun switchOffAllowsTheFirstAllowOptionAndShowsNoCard() {
        assertFalse(ASK_WRITE_SHELL_DEFAULT)
        assertEquals("Write & shell", ASK_SWITCH_LABEL)
        val decision = permissionDecision(ASK_WRITE_SHELL_DEFAULT, mixed)
        assertNull(decision.card)
        assertEquals("allow-once", decision.optionId)
        val empty = permissionDecision(false, JSONObject("""{"options":[]}"""))
        assertEquals("allow-once", empty.optionId)
        assertNull(empty.card)
    }

    @Test
    fun switchOnReturnsTheRequestOptionsAndNotTheAutoAllow() {
        val off = permissionDecision(false, mixed)
        val on = permissionDecision(true, mixed)
        assertNull(on.optionId)
        assertEquals(listOf("reject-once", "allow-once", "allow-always"), on.card!!.map { it.optionId })
        assertNotEquals(off.optionId, on.card.joinToString(","))
    }

    @Test
    fun deletionCardDeniesDeletionAndTheChoiceIsThatOptionId() {
        val deletion = permissionDecision(
            true,
            JSONObject(
                """{"toolCall":{"title":"Delete notes/old.md","kind":"delete"},"options":[{"optionId":"allow-once","name":"Allow once"},{"optionId":"reject-once","name":"Reject once"}]}""",
            ),
        )
        val denial = deletion.card!!.first { optionDeniesDeletion(it) }
        assertEquals("reject-once", denial.optionId)
        assertEquals(denial.optionId, permissionChoice(denial.optionId))
        val added = permissionDecision(
            true,
            JSONObject("""{"toolCall":{"title":"rm -rf build"},"options":[{"optionId":"allow-once","name":"Allow once"}]}"""),
        )
        val extra = added.card!!.first { optionDeniesDeletion(it) }
        assertEquals("reject-once", extra.optionId)
        assertTrue(extra.name.contains("Deny deletion"))
        val message = permissionChoiceMessage("7", extra.optionId)
        assertEquals("permission_choice", message!!.getString("type"))
        assertEquals("reject-once", message.getString("optionId"))
        val sent = listOf(permissionDecision(false, mixed).optionId, denial.optionId, extra.optionId, message.getString("type"))
        for (value in sent) assertNotEquals("session/load", value)
        assertNull(permissionChoice("session/load"))
        assertNull(permissionChoiceMessage("7", "session/load"))
    }

    @Test
    fun emptyOptionsFinishAndSocketOpenSendsTheSwitch() {
        val empty = permissionDecision(true, JSONObject("""{"options":[]}"""))
        assertNull(empty.card)
        assertEquals("allow-once", empty.optionId)
        val deletion = permissionDecision(
            true,
            JSONObject("""{"toolCall":{"title":"Delete notes/old.md"},"options":[]}"""),
        )
        assertEquals("reject-once", deletion.card!!.first { optionDeniesDeletion(it) }.optionId)
        val opened = permissionModeMessage(ASK_WRITE_SHELL_DEFAULT)
        assertEquals("permission_mode", opened.getString("type"))
        assertFalse(opened.getBoolean("ask"))
        assertTrue(permissionModeMessage(true).getBoolean("ask"))
    }
}
