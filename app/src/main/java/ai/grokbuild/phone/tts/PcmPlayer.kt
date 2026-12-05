package ai.grokbuild.phone.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams

/**
 * Plays 16-bit little-endian mono PCM as it arrives.
 * Playback can start on the first chunk. Speed is applied here, not in the synthesis.
 */
class PcmPlayer(private val sampleRate: Int = 24000) {
    private var track: AudioTrack? = null
    private var speed = 1f
    private var appliedSpeed = 0f
    private var writtenBytes = 0
    private var odd: Int = -1
    private var onDone: (() -> Unit)? = null
    private var ended = false
    /** False while the user has paused. A blocked write must not start playback again. */
    @Volatile private var wantPlay = true
    val heard: Boolean get() = writtenBytes > 0

    fun setSpeed(value: Float) {
        speed = value.coerceIn(1f, 3f)
        appliedSpeed = 0f
        track?.let { applySpeed(it) }
    }

    /** Returns false when the track cannot take more audio. */
    fun write(pcm: ByteArray): Boolean {
        val data = even(pcm) ?: return true
        val player = ensure() ?: return false
        val n = player.write(data, 0, data.size)
        if (n < 0) return false
        writtenBytes += n
        if (!wantPlay) {
            if (player.playState == AudioTrack.PLAYSTATE_PLAYING) player.pause()
            return true
        }
        if (player.playState != AudioTrack.PLAYSTATE_PLAYING) player.play()
        if (!wantPlay) player.pause()
        applySpeed(player)
        return true
    }

    fun pause() {
        wantPlay = false
        track?.pause()
    }

    fun resume() {
        wantPlay = true
        val player = track ?: return
        if (player.playState != AudioTrack.PLAYSTATE_PLAYING) player.play()
        applySpeed(player)
        if (ended) finishNow()
    }

    /** Calls [done] when the frames already written have been heard. */
    fun finish(done: () -> Unit) {
        onDone = done
        val player = track
        val frames = writtenBytes / 2
        if (player == null || frames <= 0) {
            finishNow()
            return
        }
        player.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(track: AudioTrack) {
                ended = true
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) finishNow()
            }

            override fun onPeriodicNotification(track: AudioTrack) = Unit
        })
        if (player.playbackHeadPosition >= frames) {
            ended = true
            finishNow()
            return
        }
        player.notificationMarkerPosition = frames
    }

    fun release() {
        onDone = null
        ended = false
        wantPlay = true
        appliedSpeed = 0f
        writtenBytes = 0
        odd = -1
        track?.runCatching {
            pause()
            flush()
            release()
        }
        track = null
    }

    private fun finishNow() {
        val done = onDone
        onDone = null
        done?.invoke()
    }

    private fun even(pcm: ByteArray): ByteArray? {
        if (pcm.isEmpty() && odd < 0) return null
        val extra = if (odd >= 0) 1 else 0
        val merged = ByteArray(pcm.size + extra)
        var n = 0
        if (odd >= 0) {
            merged[0] = odd.toByte()
            n = 1
            odd = -1
        }
        pcm.copyInto(merged, n)
        val size = merged.size
        if (size % 2 == 1) {
            odd = merged[size - 1].toInt() and 0xff
            if (size == 1) return null
            return merged.copyOf(size - 1)
        }
        return merged
    }

    private fun ensure(): AudioTrack? {
        track?.let { return it }
        val min = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) return null
        val created = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(min * 4)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (created.state != AudioTrack.STATE_INITIALIZED) {
            created.release()
            return null
        }
        track = created
        return created
    }

    private fun applySpeed(player: AudioTrack) {
        if (appliedSpeed == speed) return
        if (player.playState != AudioTrack.PLAYSTATE_PLAYING) return
        player.runCatching { playbackParams = PlaybackParams().setSpeed(speed) }
        appliedSpeed = speed
    }
}
