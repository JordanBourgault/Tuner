package tuner

import at.clavierhaus.claviertuner.dsp.Fft
import at.clavierhaus.claviertuner.tuning.Notes
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The top octave, where the engine's note finder stays silent: these strings ring for about a fifth
 * of a second, under a hammer knock louder than the note. One short window, one peak. It counts only
 * if it stands clear of its surroundings and nothing below it is much louder; otherwise it is an
 * overtone of a lower note.
 */
internal class TopNotes(private val sampleRate: Int) {
    private val re = DoubleArray(SIZE)
    private val im = DoubleArray(SIZE)
    private val mag = DoubleArray(SIZE / 2)
    private val binHz = sampleRate.toDouble() / SIZE

    /** The pitch in the last [WINDOW] samples of [x], or null. With [nearHz], only within the factor [near] of it, a semitone and a half. */
    fun find(x: FloatArray, nearHz: Double? = null, near: Double = NEAR): Double? {
        val from = x.size - WINDOW
        if (from < 0) return null
        re.fill(0.0); im.fill(0.0)
        for (i in 0 until WINDOW) re[i] = x[from + i] * (0.5 - 0.5 * cos(2 * PI * i / (WINDOW - 1)))
        Fft.transform(re, im)
        for (i in mag.indices) mag[i] = sqrt(re[i] * re[i] + im[i] * im[i])
        val lo = bin(nearHz?.let { it / near } ?: LOWEST_HZ)
        val hi = bin(nearHz?.let { it * NEAR } ?: HIGHEST_HZ).coerceAtMost(mag.size - 2)
        val top = (lo..hi).maxByOrNull { mag[it] } ?: return null
        if (top == lo || top == hi) return null
        val side = (bin(top * binHz - 500)..bin(top * binHz + 500)).filter { kotlin.math.abs(it - top) * binHz > 40 }.map { mag[it] }.sorted()
        if (db(mag[top]) - db(side[side.size / 2]) < CLEAR_DB) return null
        val lower = (bin(KNOCK_HZ)..bin(top * binHz * 0.9)).maxOf { mag[it] }
        if (nearHz == null && db(mag[top]) - db(lower) < OVER_LOWER_DB) return null
        val a = db(mag[top - 1]); val c = db(mag[top]); val d = db(mag[top + 1]); val den = a - 2 * c + d
        return (top + if (den < 0) 0.5 * (a - d) / den else 0.0) * binHz
    }

    private fun bin(hz: Double) = (hz / binHz).toInt().coerceIn(1, mag.size - 1)
    private fun db(v: Double) = 20 * log10(v + 1e-12)

    companion object {
        const val WINDOW = 6144
        private const val SIZE = 65536
        /** Just under C7. */
        private const val LOWEST_HZ = 2030.0
        private const val HIGHEST_HZ = 4500.0
        private const val NEAR = 1.09
        /** Below this is the thump of the key, not a string. */
        private const val KNOCK_HZ = 150.0
        private const val CLEAR_DB = 24.0
        private const val OVER_LOWER_DB = -6.0
        val LOWEST_MIDI = Notes.midi("C7") ?: 96
    }
}
