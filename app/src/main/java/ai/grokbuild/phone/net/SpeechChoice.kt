package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reading voice for the phone.
 * Grok speech is synthesized on the PC. The voice list comes from the TTS API.
 */
data class SpeechVoice(val id: String, val name: String, val tone: String = "")

const val SPEECH_ENGINE_ANDROID = "android"
const val SPEECH_ENGINE_GROK = "grok"

/** API default when the phone has not chosen a voice yet. */
const val SPEECH_VOICE_DEFAULT = "eve"

/** Playback pace for Grok. 1× is the synthesized pace. Android keeps the system rate. */
val SPEECH_SPEEDS = listOf(1f, 1.5f, 2f, 2.5f, 3f)

private val VOICE_ID = Regex("^[a-z0-9_-]{1,64}$")

fun speechSpeed(raw: String?): Float {
    val n = raw?.trim()?.replace(',', '.')?.toFloatOrNull() ?: return 1f
    val nearest = SPEECH_SPEEDS.minBy { kotlin.math.abs(it - n) }
    return if (kotlin.math.abs(nearest - n) > 0.26f) 1f else nearest
}

fun speechSpeedId(speed: Float): String {
    val step = speechSpeed(speed.toString())
    return if (step == step.toInt().toFloat()) step.toInt().toString() else step.toString()
}

fun speechSpeedLabel(speed: Float): String = speechSpeedId(speed) + "×"

fun speechEngineId(raw: String?): String =
    if (raw == SPEECH_ENGINE_GROK) SPEECH_ENGINE_GROK else SPEECH_ENGINE_ANDROID

/** A Grok voice id. A blank or unusable value stays on the API default. */
fun grokVoiceId(raw: String?): String {
    val text = raw?.trim()?.lowercase().orEmpty()
    return if (text.matches(VOICE_ID)) text else SPEECH_VOICE_DEFAULT
}

/** An Android [android.speech.tts.Voice] name. Blank keeps the engine default. */
fun androidVoiceId(raw: String?): String {
    val text = raw?.trim().orEmpty()
    if (text.length > 120 || text.any { it.isISOControl() }) return ""
    return text
}

/**
 * Voice to speak with after a fresh API list.
 * A saved id that the API no longer returns moves to `eve` when that id is present,
 * otherwise to the first voice the API returned.
 */
fun chosenGrokVoice(saved: String?, voices: List<SpeechVoice>): String {
    val id = grokVoiceId(saved)
    if (voices.isEmpty()) return id
    if (voices.any { it.id == id }) return id
    return voices.firstOrNull { it.id == SPEECH_VOICE_DEFAULT }?.id ?: voices.first().id
}

fun speechVoicesFromJson(text: String): List<SpeechVoice> {
    val rows = JSONObject(text.ifBlank { "{}" }).optJSONArray("voices") ?: JSONArray()
    val out = ArrayList<SpeechVoice>(rows.length())
    val seen = HashSet<String>()
    for (i in 0 until rows.length()) {
        val row = rows.optJSONObject(i) ?: continue
        val id = row.optString("id").trim().lowercase()
        if (!id.matches(VOICE_ID) || !seen.add(id)) continue
        val name = row.optString("name").trim().ifBlank { id }
        val tone = row.optString("tone").trim()
        out.add(SpeechVoice(id, name, tone))
    }
    return out
}
