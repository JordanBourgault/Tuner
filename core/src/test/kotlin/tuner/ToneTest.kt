package tuner

import kotlin.math.*
import kotlin.test.*

class ToneTest {
    private fun Tone.sound(seconds: Double) = FloatArray((seconds * SR).toInt()).also { all -> val part = FloatArray(960); for (at in 0..all.size - 960 step 960) { fill(part); part.copyInto(all, at) } }

    @Test fun theTunerFindsEveryToneInTune() {
        for (i in Instrument.entries) for (a4 in listOf(415.0, 440.0, 442.0)) for (m in i.strings) {
            val t = InstrumentTuner(i).apply { a4Hz = a4 }; val x = Tone().apply { play(Tone.ofString(m, a4)) }.sound(1.2); t.push(FloatArray(9600)); t.push(x)
            assertEquals(m, t.state.midi, "$i $a4"); assertEquals(0.0, t.state.cents!!, 0.5, "$i $m")
        }
    }

    @Test fun aPianosToneLiesOnItsCurve() {
        val c = Curve(441.0, Curve.SAMPLED.associateWith { 2e-4 * exp(0.05 * max(0, it - 45)) })
        for (m in listOf(28, 41, 60, 78, 90)) { val t = FreeTuner().apply { curve = c; lockedMidi = m }; t.push(FloatArray(19200)); t.push(Tone().apply { play(Tone.ofPiano(m, c)) }.sound(2.0)); assertEquals(0.0, t.state.cents!!, 0.7, "$m") }
    }

    @Test fun itNeverClicksAndNeverOverloads() {
        val t = Tone(); val notes = listOf(40, 45, 76, 21, 108); var all = FloatArray(0)
        for (m in notes) { t.play(Tone.ofString(m, 440.0)); all += t.sound(0.4) }; assertFalse(t.silent); t.stop(); all += t.sound(0.2); assertTrue(t.silent)
        assertTrue(all.maxOf { abs(it) } < 1.0); assertEquals(0f, all.first()); assertEquals(0f, all.last())
        // a click is a jump greater than the note's own steepest slope
        for (n in 1 until notes.size) { val at = (n * 0.4 * SR).toInt(); val here = (at - 100 until at + 6000).maxOf { abs(all[it + 1] - all[it]) }; val before = (at - 9000 until at - 200).maxOf { abs(all[it + 1] - all[it]) }; val after = (at + 8000 until min(all.size - 1, at + 16000)).maxOf { abs(all[it + 1] - all[it]) }; assertTrue(here <= 1.1f * max(before, after), "$n: $here against $before and $after") }
    }

    @Test fun aSmallSpeakerStillCarriesTheLowestString() {
        val x = Tone().apply { play(Tone.ofString(40, 440.0)) }.sound(1.0).drop(9600)
        fun power(hz: Double): Double { var a = 0.0; var b = 0.0; x.forEachIndexed { i, v -> a += v * cos(2 * PI * hz * i / SR); b += v * sin(2 * PI * hz * i / SR) }; return a * a + b * b }
        val f = 82.407; val above = (4..14).sumOf { power(it * f) }; assertTrue(above > 0.6 * (1..14).sumOf { power(it * f) })
    }
}
