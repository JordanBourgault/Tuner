package tuner.app

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

/**
 * Mono 48 kHz from the microphone with the phone's own processing off, where the phone allows it:
 * noise suppression and automatic gain would change the very overtones we measure.
 */
class Microphone(private val onSamples: (FloatArray) -> Unit, private val onFailure: () -> Unit) {
    private class Capture(val record: AudioRecord) { @Volatile var running = true }
    private var capture: Capture? = null

    /** False when the phone would only give processed sound. */
    var raw = false
        private set

    @SuppressLint("MissingPermission") // the screen starts it only once permission is given
    private fun open(source: Int): AudioRecord? = runCatching {
        AudioRecord.Builder()
            .setAudioSource(source)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(RATE * Float.SIZE_BYTES) // a second in hand
            .build()
    }.getOrNull()?.let { if (it.state == AudioRecord.STATE_INITIALIZED) it else { it.release(); null } }

    fun start() {
        if (capture != null) return
        val unprocessed = open(MediaRecorder.AudioSource.UNPROCESSED)
        raw = unprocessed != null
        val record = unprocessed ?: open(MediaRecorder.AudioSource.VOICE_RECOGNITION) ?: return onFailure()
        if (runCatching { record.startRecording() }.isFailure || record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            record.release(); return onFailure()
        }
        val mine = Capture(record).also { capture = it }
        thread(name = "microphone") {
            val buffer = FloatArray(1024)
            var failed = false
            while (mine.running) {
                val n = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (n < 0) { failed = mine.running; break }
                if (n > 0) onSamples(buffer.copyOf(n))
            }
            runCatching { record.stop() }
            record.release() // here, not in stop(): never under a read that is still going on
            if (failed) onFailure()
        }
    }

    fun stop() { capture?.running = false; capture = null }

    companion object { const val RATE = 48_000 }
}
