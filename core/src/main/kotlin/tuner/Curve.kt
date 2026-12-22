package tuner

import at.clavierhaus.claviertuner.measure.StringMeasure
import at.clavierhaus.claviertuner.settings.TunerSettings
import at.clavierhaus.claviertuner.tuning.KeyIdentifier
import at.clavierhaus.claviertuner.tuning.NoteMeasurement
import at.clavierhaus.claviertuner.tuning.Notes
import at.clavierhaus.claviertuner.tuning.TuningSession
import kotlin.math.pow

val KEYS = 21..108

/** Where every key of one piano belongs, worked out from the stiffness of a few of its strings. Never changes once made. */
class Curve(val a4Hz: Double, stiffness: Map<Int, Double>) {
    private val f1: DoubleArray
    private val b: DoubleArray

    init {
        val session = TuningSession(a4Hz, TunerSettings())
        // Only the stiffness counts. The pitch a string was found at is no guide to where it belongs, and the
        // engine refuses strings far off pitch, so each is handed over as if it stood on its note.
        for ((midi, value) in stiffness) session.record(NoteMeasurement(midi, plainHz(midi), value, 0.0, emptyList(), 0L))
        session.finishSampling()
        f1 = DoubleArray(KEYS.count()) { session.targetF1(KEYS.first + it) }
        b = DoubleArray(KEYS.count()) { session.predictedB(KEYS.first + it) }
    }

    private fun plainHz(midi: Int) = a4Hz * 2.0.pow((midi - Notes.MIDI_A4) / 12.0)

    fun f1(midi: Int): Double = f1[midi - KEYS.first]
    fun partialHz(midi: Int, k: Int): Double = k * f1(midi) * StringMeasure.ratio(k, b[midi - KEYS.first])

    /** How far the key stands from plain equal temperament, in cents. */
    fun stretch(midi: Int): Double = Notes.centsOff(f1(midi), plainHz(midi))

    companion object {
        /** The keys to measure: these say as much about a piano as many more would (docs/SPEC.md, section 1). */
        val SAMPLED: List<Int> = (TunerSettings.SAMPLE_SET + Notes.MIDI_A4).sorted()

        /** An ordinary piano, for before this one has been measured. */
        fun typical(a4Hz: Double) = Curve(a4Hz, SAMPLED.associateWith { KeyIdentifier.nominalB(it) })
    }
}
