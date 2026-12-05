package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelConfigTest {
    private val windows = listOf(256000, 500000)

    private fun model(id: String, efforts: List<String>?, windows: List<Int>?): Map<String, Any> {
        val meta = linkedMapOf<String, Any>()
        if (windows != null) meta["contextWindows"] = windows
        if (efforts != null) {
            meta["supportsReasoningEffort"] = true
            meta["reasoningEfforts"] = efforts.map { effort ->
                mapOf("id" to effort, "value" to effort, "label" to effort)
            }
        }
        return mapOf("modelId" to id, "name" to id, "_meta" to meta)
    }

    private fun fixture(): Map<String, Any> = mapOf(
        "protocolVersion" to 1,
        "_meta" to mapOf(
            "modelState" to mapOf(
                "currentModelId" to "grok-4.7",
                "availableModels" to listOf(
                    model("grok-4.7", listOf("high", "low"), windows),
                    model("grok-4.7-build-fast", null, windows),
                    model("grok-4.6", null, listOf(256000)),
                    model("grok-4.5", null, null),
                ),
            ),
        ),
    )

    @Test
    fun headerOffersWindowOnlyWhenTheModelHasMoreThanOne() {
        val offers = readModelOffers(fixture())
        val ids = offers.map { it.id }
        assertEquals(listOf("grok-4.7", "grok-4.7-build-fast", "grok-4.6", "grok-4.5"), ids)
        assertEquals(listOf("high", "low"), offers[0].efforts)
        assertEquals(listOf("256000", "500000"), offers[0].windows)
        assertEquals(listOf("256000"), offers[2].windows)
        assertEquals(emptyList<String>(), offers[3].windows)
        val controls = headerControls(offers, "grok-4.7")
        assertEquals(listOf("model", "reasoning_effort", "context_window"), controls.map { it.id })
        assertEquals(ids, controls[0].choices)
        assertEquals(listOf("high", "low"), controls[1].choices)
        assertEquals(listOf("256000", "500000"), controls[2].choices)
        assertEquals(
            listOf("model", "reasoning_effort"),
            headerControls(offers, "grok-4.6").map { it.id },
        )
        assertEquals(
            listOf("model", "reasoning_effort"),
            headerControls(offers, "grok-4.5").map { it.id },
        )
        assertEquals("256k", windowLabel("256000"))
        assertEquals("500k", windowLabel("500000"))
        assertEquals("1m", windowLabel("1000000"))
        println("assert pass model ids grok-4.7,grok-4.7-build-fast,grok-4.6,grok-4.5")
        println("assert pass efforts high,low")
        println("assert pass context window 256000,500000")
        println("assert pass one window has no choice")
    }

    @Test
    fun choiceIsConfigCallNotPromptAndChatOpenStaysHttp() {
        val modelCall = configCall("sess-1", "model", "grok-4.6")
        assertEquals("session/set_config_option", modelCall.method)
        assertEquals("model", modelCall.configId)
        assertEquals("grok-4.6", modelCall.value)
        assertFalse(modelCall.isPrompt())
        val effortCall = configCall("sess-1", "reasoning_effort", "low")
        assertEquals("session/set_config_option", effortCall.method)
        assertEquals("reasoning_effort", effortCall.configId)
        assertEquals("low", effortCall.value)
        assertFalse(effortCall.isPrompt())
        val windowCall = configCall("sess-1", "context_window", "500000", "grok-4.7-build-fast")
        assertEquals("session/set_model", windowCall.method)
        assertEquals("context_window", windowCall.configId)
        assertEquals("500000", windowCall.value)
        assertEquals("grok-4.7-build-fast", windowCall.modelId)
        assertEquals(500000L, windowCall.contextWindow)
        assertFalse(windowCall.isPrompt())
        assertFalse(windowCall.method.contains("prompt"))
        assertFalse(windowCall.value.contains("/context-window"))
        assertThrows(IllegalArgumentException::class.java) {
            configCall("sess-1", "context_window", "500k", "grok-4.7-build-fast")
        }
        assertThrows(IllegalArgumentException::class.java) {
            configCall("sess-1", "context_window", "/context-window 500000", "grok-4.7-build-fast")
        }
        assertThrows(IllegalArgumentException::class.java) {
            configCall("sess-1", "context_window", "500000", "")
        }
        val plan = chatOpenPlan()
        assertTrue(plan.resyncHttp)
        assertFalse(plan.sessionLoad)
        println("assert pass set_config_option configId model grok-4.6")
        println("assert pass set_config_option configId reasoning_effort low")
        println("assert pass set_model modelId grok-4.7-build-fast contextWindow 500000")
        println("assert pass not a prompt")
        println("assert pass chatOpenPlan resyncHttp sessionLoad false")
    }
}
