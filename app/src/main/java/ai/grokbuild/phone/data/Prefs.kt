package ai.grokbuild.phone.data

import android.content.Context
import ai.grokbuild.phone.BuildConfig
import ai.grokbuild.phone.net.hostInUrl
import ai.grokbuild.phone.net.phoneHost
import ai.grokbuild.phone.net.decodeArchived
import ai.grokbuild.phone.net.decodePlanHolds
import ai.grokbuild.phone.net.decodeSessionDrafts
import ai.grokbuild.phone.net.encodeArchived
import ai.grokbuild.phone.net.encodePlanHolds
import ai.grokbuild.phone.net.encodeSessionDrafts
import ai.grokbuild.phone.net.androidVoiceId
import ai.grokbuild.phone.net.grokVoiceId
import ai.grokbuild.phone.net.speechEngineId
import ai.grokbuild.phone.net.speechSpeed
import ai.grokbuild.phone.net.speechSpeedId

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("grok_build", Context.MODE_PRIVATE)

    var host: String
        get() = phoneHost(p.getString("host", null), BuildConfig.DEFAULT_HOST)
        set(value) { p.edit().putString("host", value.trim()).apply() }

    var port: Int
        get() = p.getInt("port", BuildConfig.DEFAULT_PORT)
        set(value) { p.edit().putInt("port", value).apply() }

    var token: String
        get() = p.getString("token", BuildConfig.DEFAULT_TOKEN) ?: BuildConfig.DEFAULT_TOKEN
        set(value) { p.edit().putString("token", value.trim()).apply() }

    /** Auto-read of a finished agent message. Off until the user turns it on. */
    var autoSpeak: Boolean
        get() = p.getBoolean("auto_speak", false)
        set(value) { p.edit().putBoolean("auto_speak", value).apply() }

    /** `android` or `grok`. Anything else stays on the phone voice. */
    var speechEngine: String
        get() = speechEngineId(p.getString("speech_engine", null))
        set(value) { p.edit().putString("speech_engine", speechEngineId(value)).apply() }

    /** Grok voice id last chosen. The menu itself comes from the API. */
    var grokVoice: String
        get() = grokVoiceId(p.getString("speech_voice_grok", null))
        set(value) { p.edit().putString("speech_voice_grok", grokVoiceId(value)).apply() }

    /** Android voice name. Blank keeps the engine default. */
    var androidVoice: String
        get() = androidVoiceId(p.getString("speech_voice_android", null))
        set(value) { p.edit().putString("speech_voice_android", androidVoiceId(value)).apply() }

    /** Grok playback pace. 1 leaves the synthesized pace. Android is unchanged. */
    var speechSpeed: Float
        get() = speechSpeed(p.getString("speech_speed", null))
        set(value) { p.edit().putString("speech_speed", speechSpeedId(value)).apply() }

    /** The system notification dialog was already shown. A later ask uses Settings. */
    var notificationAsked: Boolean
        get() = p.getBoolean("notification_asked", false)
        set(value) { p.edit().putBoolean("notification_asked", value).apply() }

    /** Unsent composer text, one entry per session, kept until that session sends it. */
    fun sessionDrafts(): Map<String, String> = decodeSessionDrafts(p.getString("session_drafts", null))

    fun saveSessionDrafts(drafts: Map<String, String>) {
        p.edit().putString("session_drafts", encodeSessionDrafts(drafts)).apply()
    }

    /** Sessions whose approval box was dismissed while the file still says it is waiting. */
    fun planHolds(): Set<String> = decodePlanHolds(p.getString("plan_holds", null))

    fun savePlanHolds(ids: Set<String>) {
        p.edit().putString("plan_holds", encodePlanHolds(ids)).apply()
    }

    /** Project grouping on the session list. Off keeps the flat newest-first list. */
    var sessionsByProject: Boolean
        get() = p.getBoolean("sessions_by_project", false)
        set(value) { p.edit().putBoolean("sessions_by_project", value).apply() }

    /** Session ids hidden in the phone archive folder. The PC directory is unchanged. */
    fun archivedSessions(): Set<String> = decodeArchived(p.getString("archived_sessions", null))

    fun saveArchivedSessions(ids: Set<String>) {
        p.edit().putString("archived_sessions", encodeArchived(ids)).apply()
    }

    val httpBase: String get() = "http://${hostInUrl(host)}:$port"
    val wsUrl: String get() = "ws://${hostInUrl(host)}:$port/ws?token=${java.net.URLEncoder.encode(token, "UTF-8")}"
}
