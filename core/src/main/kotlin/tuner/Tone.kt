package tuner

import kotlin.math.*

/**
 * A steady note to tune by ear to. A phone's speaker gives next to nothing below 300 Hz, so the note is carried by its
 * overtones: the ear hears the pitch they belong to, also when the lowest is missing. No clicks: it swells and fades,
 * and another note begins once the last one has faded. Not thread-safe.
 */
class Tone(private val sampleRate: Int = 48_000) {
    private class Voice(val step: Double, val loud: Double, var phase: Double)
    private var voices = emptyList<Voice>()
    private var next: List<Voice>? = null
    private var gain = 0.0
    /** Nothing more to hear. */
    val silent get() = gain == 0.0 && (next ?: voices).isEmpty()

    /** [partials]: the frequencies of the note's overtones, the fundamental first. */
    fun play(partials: List<Double>) {
        val kept = partials.filter { it < HIGHEST_HZ }.take(MOST)
        // loud where a small speaker is, and softer the higher the overtone
        val raw = kept.mapIndexed { k, hz -> hz to (k + 1.0).pow(-0.9) * (hz / SPEAKER_HZ).coerceAtMost(1.0).pow(1.3) }
        val sum = sqrt(raw.sumOf { it.second * it.second })
        // started one after the other (Schroeder): all at once they would pile up into one high peak and distort
        next = raw.mapIndexed { k, (hz, loud) -> Voice(2 * PI * hz / sampleRate, LEVEL * loud / sum, PI * k * (k + 1) / raw.size % (2 * PI)) }
    }
    fun stop() { next = emptyList() }

    fun fill(out: FloatArray) {
        for (i in out.indices) {
            if (next != null) { gain = max(0.0, gain - 1 / (FADE_S * sampleRate)); if (gain == 0.0) { voices = next!!; next = null } }
            else if (voices.isNotEmpty() && gain < 1) gain = min(1.0, gain + 1 / (SWELL_S * sampleRate))
            var v = 0.0
            for (o in voices) { v += o.loud * sin(o.phase); o.phase += o.step; if (o.phase > 2 * PI) o.phase -= 2 * PI }
            out[i] = (v * gain * gain * (3 - 2 * gain)).coerceIn(-1.0, 1.0).toFloat()
        }
        if (voices.isEmpty()) gain = 0.0
    }

    companion object {
        private const val MOST = 14
        private const val HIGHEST_HZ = 7000.0
        private const val SPEAKER_HZ = 500.0
        private const val LEVEL = 0.35
        private const val FADE_S = 0.04
        private const val SWELL_S = 0.08

        /** A thin string: its overtones are whole multiples. */
        fun ofString(midi: Int, a4Hz: Double): List<Double> { val f = a4Hz * 2.0.pow((midi - 69) / 12.0); return (1..MOST).map { it * f } }
        /** A piano's: as stiff as the piano's own strings, so that the overtones can be matched too. */
        fun ofPiano(midi: Int, curve: Curve): List<Double> = (1..MOST).map { curve.partialHz(midi, it) }
    }
}
