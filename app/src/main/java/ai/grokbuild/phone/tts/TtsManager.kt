package ai.grokbuild.phone.tts

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import ai.grokbuild.phone.net.SPEECH_ENGINE_GROK
import ai.grokbuild.phone.net.SPEECH_VOICE_DEFAULT
import ai.grokbuild.phone.net.SpeakableText
import ai.grokbuild.phone.net.SpeechVoice
import ai.grokbuild.phone.net.androidVoiceId
import ai.grokbuild.phone.net.grokVoiceId
import ai.grokbuild.phone.net.speechEngineId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Android [TextToSpeech] for reading chat bubbles aloud.
 * Prefers `en-US`, falls back to the system default.
 *
 * Pause/resume: [UtteranceProgressListener.onRangeStart] tracks char offset;
 * [pause] stops and keeps position; [speak] on the same paused text resumes.
 */
object TtsManager {
    private const val TAG = "GrokBuild.TTS"

    data class PlaybackState(
        val text: String? = null,
        val isPlaying: Boolean = false,
        val isPaused: Boolean = false,
        val position: Int = 0,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    @Volatile var engine: String = speechEngineId(null)
    @Volatile var grokVoice: String = SPEECH_VOICE_DEFAULT
    @Volatile var androidVoice: String = ""
    private val _androidVoices = MutableStateFlow<List<SpeechVoice>>(emptyList())
    val androidVoices: StateFlow<List<SpeechVoice>> = _androidVoices.asStateFlow()
    @Volatile private var basePosition: Int = 0
    @Volatile private var playingGrok: Boolean = false
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ready: Boolean = false
    @Volatile private var grokFetch: ((String, String, (ByteArray) -> Boolean) -> Unit)? = null
    private val pcm = PcmPlayer()
    @Volatile var speed: Float = 1f
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val fetchThread = Executors.newSingleThreadExecutor()
    @Volatile private var pending: String? = null
    @Volatile private var chunks: List<String> = emptyList()
    @Volatile private var chunkIndex: Int = 0
    @Volatile private var playGen: Int = 0
    @Volatile private var expectedId: String = ""
    private val follow = ArrayDeque<String>()
    private val gate = Any()

    private val progressListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
            _state.update { it.copy(position = basePosition + end) }
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId == null || utteranceId != expectedId) return
            val current = _state.value
            if (current.isPaused) return
            val full = current.text
            val next = chunkIndex + 1
            val queued = synchronized(gate) {
                if (full.isNullOrBlank() || next >= chunks.size) {
                    if (follow.isEmpty()) {
                        _state.value = PlaybackState()
                        basePosition = 0
                        expectedId = ""
                        null
                    } else {
                        follow.removeFirst()
                    }
                } else {
                    null
                }
            }
            if (full.isNullOrBlank() || next >= chunks.size) {
                if (queued != null) speakInternal(queued, clearFollow = false)
                return
            }
            chunkIndex = next
            basePosition = 0
            playChunk(full, playGen)
        }

        @Deprecated("Android 21+ uses onError(utteranceId, errorCode)")
        override fun onError(utteranceId: String?) {
            failUtterance(utteranceId, -1)
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            failUtterance(utteranceId, errorCode)
        }
    }

    fun init(context: Context) {
        if (tts != null) return
        val app = context.applicationContext
        tts = TextToSpeech(app) { status ->
            if (status != TextToSpeech.SUCCESS) {
                Log.e(TAG, "TTS engine init FAILED status=$status")
                ready = false
                pending = null
                _state.value = PlaybackState(error = "Voice output is unavailable.")
                return@TextToSpeech
            }
            val preferred = Locale.US
            val result = tts?.setLanguage(preferred)
            when (result) {
                TextToSpeech.LANG_MISSING_DATA,
                TextToSpeech.LANG_NOT_SUPPORTED,
                -> {
                    val fallback = Locale.getDefault()
                    Log.w(TAG, "English voice unavailable (result=$result), fallback ${fallback.toLanguageTag()}")
                    tts?.setLanguage(fallback)
                }
                else -> {
                    val voiceName = tts?.voice?.name ?: "<unknown>"
                    Log.i(TAG, "TTS ready, voice=$voiceName, lang=en-US, result=$result")
                }
            }
            tts?.setOnUtteranceProgressListener(progressListener)
            ready = true
            applyAndroidVoice()
            refreshAndroidVoices()
            pending?.let { queued ->
                pending = null
                speakInternal(queued, clearFollow = false)
            }
        }
    }

    /** Grok reads through the PC. A failed fetch keeps the Android voice for that text. */
    fun configure(
        engineId: String,
        grokVoiceRaw: String,
        androidVoiceRaw: String,
        speedRaw: Float,
        fetch: (String, String, (ByteArray) -> Boolean) -> Unit,
    ) {
        engine = speechEngineId(engineId)
        grokVoice = grokVoiceId(grokVoiceRaw)
        androidVoice = androidVoiceId(androidVoiceRaw)
        speed = speedRaw.coerceIn(1f, 3f)
        pcm.setSpeed(speed)
        grokFetch = fetch
        applyAndroidVoice()
    }

    /** Changes Grok playback pace without starting the sentence again. */
    fun applyPlaybackSpeed(value: Float) {
        speed = value.coerceIn(1f, 3f)
        pcm.setSpeed(speed)
    }

    /** Installed voices on this phone matching English or the device locale. */
    fun refreshAndroidVoices() {
        val engine = tts ?: return
        val deviceLang = Locale.getDefault().language
        val voices = engine.voices.orEmpty()
            .filter {
                val lang = it.locale?.language
                lang.equals("en", ignoreCase = true) || lang.equals(deviceLang, ignoreCase = true)
            }
            .sortedBy { it.name }
            .map { voice ->
                val where = if (voice.isNetworkConnectionRequired) "network" else "on device"
                SpeechVoice(voice.name, "${voice.name} ($where)")
            }
        _androidVoices.value = voices
    }

    /** Reads [text] after whatever is already playing. A manual [speak] still replaces the queue. */
    fun enqueue(text: String) {
        if (text.isBlank()) return
        val startNow = synchronized(gate) {
            val current = _state.value
            val busy = current.isPlaying || current.isPaused || pending != null || follow.isNotEmpty()
            if (busy) {
                follow.addLast(text)
                false
            } else {
                true
            }
        }
        if (startNow) speakInternal(text, clearFollow = false)
    }

    fun speak(text: String) {
        speakInternal(text, clearFollow = true)
    }

    private fun speakInternal(text: String, clearFollow: Boolean, forceAndroid: Boolean = false) {
        if (clearFollow) synchronized(gate) { follow.clear() }
        if (text.isBlank()) return
        if (!forceAndroid && engine == SPEECH_ENGINE_GROK && grokFetch != null) {
            speakGrok(text)
            return
        }
        playingGrok = false
        applyAndroidVoice()
        val engine = tts
        if (!ready || engine == null) {
            Log.w(TAG, "speak queued — TTS not ready")
            pending = text
            _state.value = PlaybackState(text = text, isPlaying = true)
            return
        }
        val current = _state.value
        if (current.text == text && current.isPaused && chunks.isNotEmpty()) {
            basePosition = current.position.coerceAtLeast(0)
            playGen += 1
            playChunk(text, playGen)
            return
        }
        chunks = SpeakableText.speechSlices(text, maxSliceLen())
        chunkIndex = 0
        basePosition = 0
        if (chunks.isEmpty()) {
            _state.value = PlaybackState()
            return
        }
        playGen += 1
        _state.value = PlaybackState(text = text, isPlaying = true)
        playChunk(text, playGen)
    }

    private fun maxSliceLen(): Int {
        val reported = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000)
        return (reported.coerceIn(200, 3500) - 1).coerceAtLeast(1)
    }

    private fun playChunk(full: String, gen: Int) {
        val engine = tts
        val chunk = chunks.getOrNull(chunkIndex)
        if (engine == null || chunk.isNullOrBlank() || gen != playGen) {
            if (gen == playGen) _state.value = PlaybackState(error = "Failed to start reading.")
            return
        }
        val from = basePosition.coerceIn(0, chunk.length)
        val piece = chunk.substring(from).trim()
        if (piece.isBlank()) {
            chunkIndex += 1
            basePosition = 0
            if (chunkIndex >= chunks.size) {
                val nextText = synchronized(gate) { if (follow.isEmpty()) null else follow.removeFirst() }
                if (nextText == null) _state.value = PlaybackState()
                else speakInternal(nextText, clearFollow = false)
                return
            }
            playChunk(full, gen)
            return
        }
        val utteranceId = "gb-$gen-$chunkIndex"
        expectedId = utteranceId
        _state.value = PlaybackState(text = full, isPlaying = true, position = from)
        val code = engine.speak(piece, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (code == TextToSpeech.ERROR && gen == playGen) {
            Log.w(TAG, "speak ERROR len=${piece.length}")
            expectedId = ""
            _state.value = PlaybackState(error = "Failed to start reading.")
        }
    }

    private fun failUtterance(utteranceId: String?, errorCode: Int) {
        Log.w(TAG, "onError utteranceId=$utteranceId code=$errorCode")
        if (utteranceId != null && utteranceId != expectedId) return
        synchronized(gate) { follow.clear() }
        expectedId = ""
        basePosition = 0
        _state.value = PlaybackState(error = "Failed to start reading.")
    }

    private fun speakGrok(text: String) {
        val current = _state.value
        if (current.text == text && current.isPaused && playingGrok) {
            _state.value = current.copy(isPlaying = true, isPaused = false, error = null)
            pcm.resume()
            return
        }
        val fetch = grokFetch
        if (fetch == null) {
            speakInternal(text, clearFollow = false, forceAndroid = true)
            return
        }
        playGen += 1
        val gen = playGen
        playingGrok = true
        pcm.release()
        pcm.setSpeed(speed)
        _state.value = PlaybackState(text = text, isPlaying = true)
        val voiceId = grokVoice
        fetchThread.execute {
            var heard = false
            runCatching {
                fetch(text, voiceId) { chunk ->
                    if (gen != playGen) return@fetch false
                    val wrote = pcm.write(chunk)
                    if (pcm.heard) heard = true
                    wrote && gen == playGen
                }
            }
            main.post {
                if (gen != playGen) return@post
                if (!heard) {
                    fallbackAndroid(text, gen)
                    return@post
                }
                pcm.finish { main.post { onGrokDone(text, gen) } }
            }
        }
    }

    private fun onGrokDone(full: String, gen: Int) {
        if (gen != playGen || _state.value.isPaused) return
        val queued = synchronized(gate) { if (follow.isEmpty()) null else follow.removeFirst() }
        pcm.release()
        playingGrok = false
        if (queued == null) _state.value = PlaybackState()
        else speakInternal(queued, clearFollow = false)
    }

    private fun fallbackAndroid(full: String, gen: Int) {
        if (gen != playGen) return
        pcm.release()
        playingGrok = false
        speakInternal(full, clearFollow = false, forceAndroid = true)
    }

    private fun applyAndroidVoice() {
        val engine = tts ?: return
        val result = engine.setLanguage(Locale.US)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale.getDefault())
        }
        val wanted = androidVoice
        val match = engine.voices?.firstOrNull { it.name == wanted }
        if (match != null) engine.setVoice(match)
    }

    fun pause() {
        val current = _state.value
        if (!current.isPlaying) return
        _state.value = current.copy(isPlaying = false, isPaused = true)
        if (playingGrok) pcm.pause()
        else tts?.stop()
    }

    fun dismissError() {
        val current = _state.value
        if (current.error != null && !current.isPlaying) _state.value = PlaybackState()
    }

    fun stop() {
        pending = null
        synchronized(gate) { follow.clear() }
        playGen += 1
        playingGrok = false
        expectedId = ""
        chunks = emptyList()
        chunkIndex = 0
        _state.value = PlaybackState()
        basePosition = 0
        pcm.release()
        tts?.stop()
    }
}
