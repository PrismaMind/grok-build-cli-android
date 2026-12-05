package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaitQueueTest {
    @Test
    fun twoOrdinarySendsKeepBothTextsInOrder() {
        val first = classifySend(busy = true, immediate = false, text = "první")
        val second = classifySend(busy = true, immediate = false, text = "druhá")
        assertFalse(first.cancel)
        assertTrue(first.store)
        assertFalse(second.cancel)
        assertTrue(second.store)
        val items = waitingFromQueued(
            JSONArray()
                .put(JSONObject().put("id", "1").put("text", first.text))
                .put(JSONObject().put("id", "2").put("text", second.text)),
        )
        assertEquals(listOf("první", "druhá"), items.map { it.text })
    }

    @Test
    fun editingOneChangesTheTextThatWillRun() {
        val items = listOf(WaitingText("1", "první"), WaitingText("2", "druhá"))
        val edited = editWaitingList(items, "1", "první upravená")
        assertEquals("první upravená", edited!![0].text)
        assertEquals("druhá", edited[1].text)
        val message = queueEditMessage("1", "první upravená")
        assertEquals("queue_edit", message!!.getString("type"))
        assertEquals("první upravená", message.getString("text"))
        assertNull(queueEditMessage("1", "  "))
    }

    @Test
    fun discardingOneRemovesItAndKeepsTheOther() {
        val items = listOf(WaitingText("1", "nechat"), WaitingText("2", "zahodit"))
        val left = discardWaitingList(items, "2")
        assertEquals(listOf("nechat"), left!!.map { it.text })
        assertEquals("queue_discard", queueDiscardMessage("2")!!.getString("type"))
        assertNull(discardWaitingList(left, "2"))
    }

    @Test
    fun hnedIsNotStoredAndOrdinarySendDoesNotCancel() {
        val waiting = listOf(WaitingText("1", "čeká"))
        val now = classifySend(busy = true, immediate = true, text = "hned")
        assertFalse(now.store)
        assertTrue(now.cancel)
        assertEquals("hned", now.text)
        assertEquals(listOf("čeká"), waiting.map { it.text })
        val plain = classifySend(busy = true, immediate = false, text = "ještě")
        assertFalse(plain.cancel)
        assertTrue(plain.store)
        assertFalse(classifySend(busy = false, immediate = false, text = "volno").store)
    }

    @Test
    fun hnedOnAWaitingTextIsQueueNow() {
        val message = queueNowMessage("2")
        assertEquals("queue_now", message!!.getString("type"))
        assertEquals("2", message.getString("id"))
        assertNull(queueNowMessage("  "))
    }

    @Test
    fun anOlderQueueSnapshotDoesNotBringADeliveredTextBack() {
        val waiting = listOf(WaitingText("1", "čeká"), WaitingText("2", "hotovo"))
        val delivered = acceptWaitingText(waiting, "hotovo", emptySet())
        assertEquals(listOf("čeká"), delivered!!.items.map { it.text })
        val stale = applyQueue(4, 3, waiting, delivered.accepted)
        assertNull(stale)
        val sameAge = applyQueue(4, 4, waiting, delivered.accepted)
        assertEquals(listOf("čeká"), sameAge!!.items.map { it.text })
        val fresh = applyQueue(4, 5, listOf(WaitingText("1", "čeká")), delivered.accepted)
        assertEquals(listOf("čeká"), fresh!!.items.map { it.text })
        assertTrue(fresh.accepted.isEmpty())
        val afterReconnect = applyQueue(-1, 0, emptyList(), delivered.accepted)
        assertEquals(emptyList<WaitingText>(), afterReconnect!!.items)
    }

    @Test
    fun blankDraftDoesNotSendAndAPromptIsOneTextBlock() {
        assertNull(promptMessage("sid", "C:\\work", "   ", immediate = false))
        val message = promptMessage("sid", "C:\\work", "pokračuj", immediate = true)!!
        assertEquals("prompt", message.getString("type"))
        assertEquals("pokračuj", message.getString("text"))
        assertTrue(message.getBoolean("immediate"))
        val blocks = message.getJSONArray("prompt")
        assertEquals(1, blocks.length())
        assertEquals("text", blocks.getJSONObject(0).getString("type"))
        assertEquals("pokračuj", blocks.getJSONObject(0).getString("text"))
        assertFalse(message.has("systemPromptOverride"))
    }
}
