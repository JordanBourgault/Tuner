package tuner

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/** Where the piano stands before anything is touched: a few keys, one after the other, no mutes. */
class PitchCheck(a4Hz: Double) {
    private val tuner = FreeTuner().apply { curve = Curve.typical(a4Hz); farFlat = true; lockedMidi = NOTES.first() }
    private val readings = ArrayList<Double>()
    private var strikesBefore = 0
    private var strike = 0

    var heard: List<Heard> = emptyList()
        private set
    /** The key to play now; null when done. */
    val next: Int? get() = NOTES.getOrNull(heard.size)

    fun push(samples: FloatArray) {
        for (from in samples.indices step FreeTuner.HOP) {
            val midi = next ?: return
            val t = tuner.push(samples.copyOfRange(from, minOf(from + FreeTuner.HOP, samples.size)))
            if (t.strikes == strikesBefore) continue // still the last key ringing
            if (t.strikes != strike) { strike = t.strikes; readings.clear() }
            t.cents?.takeIf { t.sounding }?.let { readings += it }
            if (readings.size >= ENOUGH) take(Heard(midi, readings.takeLast(ENOUGH / 2).sorted()[ENOUGH / 4]))
        }
    }

    /** A key that cannot be read, or has no working string. */
    fun skip() { if (next != null) take(Heard(NOTES[heard.size], null)) }

    private fun take(h: Heard) {
        heard = heard + h
        readings.clear(); strikesBefore = tuner.state.strikes
        next?.let { tuner.lockedMidi = it }
    }

    companion object {
        /** Spread over the keyboard, none an octave from the one before, so a ringing key is not mistaken for the next. */
        val NOTES = listOf(29, 40, 50, 60, 69, 77, 84, 91)
        private const val ENOUGH = 16
    }
}

/** What a pitch check means. [average] in cents, + is sharp. */
data class PitchVerdict(val average: Double, val spread: Double, val advice: Advice, val suggestedA4: Double?,
    /** For a piano far flat: the pitch at which its strings could stay about where they are. */
    val lowA4: Double? = null) {
    enum class Advice { READY, ROUGH_PASS_FIRST, FAR_OFF, VERY_FAR_OFF }

    /** Best brought near pitch before anything is measured. */
    val far get() = advice == Advice.FAR_OFF || advice == Advice.VERY_FAR_OFF
    /** Too far off, or too uneven, for one fine tuning to hold. */
    val rough get() = advice != Advice.READY || spread > UNEVEN

    companion object {
        private const val UNEVEN = 40.0
        const val LOWEST_A4 = 415.0

        /** Null when too little was heard to say. */
        fun of(heard: List<Heard>, a4Hz: Double): PitchVerdict? {
            val c = heard.mapNotNull { it.cents }.sorted()
            if (c.size < 4) return null
            val middle = (c[c.size / 2] + c[(c.size - 1) / 2]) / 2
            val advice = when { abs(middle) < 10 -> Advice.READY; abs(middle) <= 40 -> Advice.ROUGH_PASS_FIRST; abs(middle) <= 100 -> Advice.FAR_OFF; else -> Advice.VERY_FAR_OFF }
            // a piano a little off as a whole can stay where it is: every string moves less and holds better
            val near = round(a4Hz * 2.0.pow(middle / 1200) * 2) / 2
            return PitchVerdict(middle, c.last() - c.first(), advice, near.takeIf { advice == Advice.READY && abs(middle) >= 3 },
                near.takeIf { middle < -40 }?.coerceAtLeast(LOWEST_A4))
        }
    }
}
