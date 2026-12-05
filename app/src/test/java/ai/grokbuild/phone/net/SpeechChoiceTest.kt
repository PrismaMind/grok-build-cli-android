package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechChoiceTest {
    @Test
    fun engineFallsBackToAndroid() {
        assertEquals(SPEECH_ENGINE_ANDROID, speechEngineId(null))
        assertEquals(SPEECH_ENGINE_ANDROID, speechEngineId("eve"))
        assertEquals(SPEECH_ENGINE_GROK, speechEngineId("grok"))
    }

    @Test
    fun grokVoiceKeepsATokenAndDropsGarbage() {
        assertEquals("eve", grokVoiceId(null))
        assertEquals("eve", grokVoiceId(" "))
        assertEquals("ara", grokVoiceId("Ara"))
        assertEquals("eve", grokVoiceId("../eve"))
    }

    @Test
    fun chosenVoiceFollowsTheApiList() {
        val voices = listOf(
            SpeechVoice("rex", "Rex"),
            SpeechVoice("sal", "Sal"),
        )
        assertEquals("rex", chosenGrokVoice("rex", voices))
        assertEquals("rex", chosenGrokVoice("eve", voices))
        assertEquals("eve", chosenGrokVoice("gone", listOf(SpeechVoice("eve", "Eve"), SpeechVoice("ara", "Ara"))))
        assertEquals("eve", chosenGrokVoice("eve", emptyList()))
    }

    @Test
    fun speedSnapsToHalfSteps() {
        assertEquals(1f, speechSpeed(null))
        assertEquals(2f, speechSpeed("2"))
        assertEquals(1.5f, speechSpeed("1,5"))
        assertEquals(3f, speechSpeed("3.1"))
        assertEquals(1f, speechSpeed("9"))
        assertEquals("2.5×", speechSpeedLabel(2.5f))
    }

    @Test
    fun voiceJsonKeepsApiIdsOnly() {
        val voices = speechVoicesFromJson(
            """{"voices":[{"id":"leo","name":"Leo","tone":"strong"},{"id":"leo","name":"dup"},{"id":"bad id"}]}""",
        )
        assertEquals(1, voices.size)
        assertEquals("leo", voices[0].id)
        assertEquals("Leo", voices[0].name)
        assertEquals("strong", voices[0].tone)
    }
}
