package tuner.app

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import tuner.Tone
import kotlin.concurrent.thread

/** Plays a [Tone] until told to stop. It fades out by itself, on a thread of its own. */
class Speaker {
    private class Voice(val tone: Tone) { @Volatile var running = true }
    private var voice: Voice? = null

    fun play(partials: List<Double>) {
        voice?.let { v -> synchronized(v.tone) { v.tone.play(partials) }; return }
        val track = runCatching {
            val format = AudioFormat.Builder().setSampleRate(Microphone.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build()
            val least = AudioTrack.getMinBufferSize(Microphone.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            AudioTrack.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(least, 4 * PIECE * Float.SIZE_BYTES))
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build().also { it.play() }
        }.getOrNull() ?: return
        val mine = Voice(Tone(Microphone.RATE).apply { play(partials) }).also { voice = it }
        thread(name = "speaker") {
            val part = FloatArray(PIECE)
            while (true) {
                if (synchronized(mine.tone) { mine.tone.silent && !mine.running }) break
                synchronized(mine.tone) { mine.tone.fill(part) }
                if (track.write(part, 0, part.size, AudioTrack.WRITE_BLOCKING) < 0) break
            }
            runCatching { track.stop() }; track.release()
        }
    }

    fun stop() { voice?.let { v -> synchronized(v.tone) { v.tone.stop(); v.running = false } }; voice = null }

    private companion object { const val PIECE = 960 }
}
