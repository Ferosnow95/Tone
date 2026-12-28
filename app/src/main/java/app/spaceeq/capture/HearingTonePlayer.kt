package app.spaceeq.capture

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import app.spaceeq.core.HearingStaircase
import app.spaceeq.core.HearingTone

/**
 * Plays the tone of a hearing test step: [show] after every answer, [stop] when the screen goes away.
 * The track cannot be captured, so Tone does not process its own test tones.
 */
class HearingTonePlayer {
    private val tone = HearingTone(RATE)
    @Volatile private var running = false
    private var thread: Thread? = null

    fun show(s: HearingStaircase): Boolean {
        if (s.done) { stop(); return true }
        tone.freq = s.freq; tone.rightEar = s.rightEar; tone.levelDb = s.levelDb
        return running || start()
    }

    private fun start(): Boolean {
        val track = runCatching {
            val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT).coerceAtLeast(FRAMES * 8)
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(min * 2)
                .build()
        }.getOrNull() ?: return false
        running = true
        thread = Thread({
            val pcm = FloatArray(FRAMES * 2)
            runCatching {
                track.play()
                while (running) {
                    tone.fill(pcm, FRAMES)
                    if (track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) < 0) break
                }
            }
            running = false
            runCatching { track.pause(); track.flush() }
            track.release()
        }, "tone-hearing").also { it.start() }
        return true
    }

    fun stop() {
        running = false
        runCatching { thread?.join(300) }
        thread = null
    }

    private companion object { const val RATE = 48000; const val FRAMES = 512 }
}
