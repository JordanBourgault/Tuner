package tuner

import at.clavierhaus.claviertuner.measure.StringMeasure
import at.clavierhaus.claviertuner.tuning.KeyIdentifier
import at.clavierhaus.claviertuner.tuning.Notes
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

/** Measures one string of [midi]. It is played until two strikes agree, since one wrong value would bend the whole curve. */
class StringSampler(val midi: Int, a4Hz: Double, private val clock: () -> Long = System::currentTimeMillis) {
    enum class Step { PLAY, LISTENING, AGAIN, DIFFERENT, UNCLEAR, DONE }

    var step = Step.PLAY
        private set
    var result: Sample? = null
        private set

    private val curve = Curve.typical(a4Hz)
    private val tuner = FreeTuner(RATE).apply { this.curve = this@StringSampler.curve; farFlat = true; lockedMidi = midi }
    private val recent = FloatArray((RATE * 3.0).toInt() / FreeTuner.HOP * FreeTuner.HOP)
    private var strike = 0
    /** Samples since the strike being listened to; -1 when none is. */
    private var since = -1
    private var rough: Double? = null
    private val takes = ArrayList<Sample>()
    private val listenFor = (RATE * when { midi < 60 -> 2.4; midi < 84 -> 1.8; else -> 1.2 }).toInt()

    fun push(samples: FloatArray) {
        for (from in samples.indices step FreeTuner.HOP) {
            if (step == Step.DONE) return
            hear(samples.copyOfRange(from, minOf(from + FreeTuner.HOP, samples.size)))
        }
    }

    private fun hear(part: FloatArray) {
        recent.copyInto(recent, 0, part.size); part.copyInto(recent, recent.size - part.size)
        val t = tuner.push(part)
        if (t.strikes != strike) {
            // a release thump late in a good strike must not throw it away
            if (since >= RATE * LEAST_S && rough != null) measure()
            if (step == Step.DONE) return
            strike = t.strikes; since = 0; rough = null
            step = Step.LISTENING
        }
        if (since < 0) return
        since += part.size
        t.cents?.takeIf { t.sounding }?.let { rough = it }
        if (since >= listenFor) measure()
    }

    private fun measure() {
        val length = (since + RATE / 4).coerceAtMost(recent.size)
        since = -1
        val guess = rough?.let { curve.f1(midi) * 2.0.pow(it / 1200) }
        val nominal = KeyIdentifier.nominalB(midi)
        val m = guess?.let { StringMeasure.measure(recent.copyOfRange(recent.size - length, recent.size), RATE, midi, it, nominal) }
        // with fewer than two partials the stiffness is only the guess it started from
        if (m == null || m.partials.size < 2 || m.b !in nominal / PLAUSIBLE..nominal * PLAUSIBLE) { step = Step.UNCLEAR; return }
        val take = Sample(midi, m.f1Hz, m.b, clock())
        val same = takes.lastOrNull { agree(it, take) }
        takes += take; if (takes.size > 4) takes.removeAt(0)
        if (same == null) { step = if (takes.size == 1) Step.AGAIN else Step.DIFFERENT; return }
        result = take.copy(f1Hz = (same.f1Hz + take.f1Hz) / 2, stiffness = (same.stiffness + take.stiffness) / 2)
        step = Step.DONE
    }

    private fun agree(a: Sample, b: Sample): Boolean {
        val apart = abs(a.stiffness - b.stiffness)
        return abs(Notes.centsOff(a.f1Hz, b.f1Hz)) <= 5 && (apart <= 0.12 * max(a.stiffness, b.stiffness) || apart <= SMALL)
    }

    private companion object {
        const val RATE = 48_000
        const val LEAST_S = 0.9
        const val PLAUSIBLE = 8.0
        /** Moves the fourth partial by half a cent. */
        const val SMALL = 4e-5
    }
}
