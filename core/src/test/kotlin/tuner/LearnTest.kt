package tuner

import at.clavierhaus.claviertuner.tuning.Notes
import java.io.File
import kotlin.math.*
import kotlin.test.*

/** An uneven piano, stiffer than most, that follows none of the engine's own formulas. */
private fun real(m: Int) = (if (m < 44) 2.2e-4 * exp(0.035 * (43 - m)) else 1.3e-4 * exp(0.075 * (m - 44))) * (1 + 0.08 * sin(m * 1.7))
private fun FloatArray.chunks() = (indices step 700).map { copyOfRange(it, min(it + 700, size)) } // not a multiple of the hop, as a phone may give

class LearnTest {
    private fun sampler(m: Int) = StringSampler(m, 440.0) { 5L }
    private fun StringSampler.hear(x: FloatArray) = apply { x.chunks().forEach(::push) }

    @Test fun aFlatUnevenPianoIsLearnedAndItsCurveIsRight() {
        val samples = Curve.SAMPLED.parallelStream().map { m ->
            val s = sampler(m); val x = string(m, -45.0, 3.2, stiffness = real(m))
            s.hear(x); assertNotEquals(StringSampler.Step.DONE, s.step, "one strike is not enough"); s.hear(x)
            assertEquals(StringSampler.Step.DONE, s.step, Notes.name(m)); s.result!!
        }.toList()
        for (s in samples) assertEquals(1.0, s.stiffness / real(s.midi), 0.05, Notes.name(s.midi))
        val learned = Piano("x", "x", samples = samples).curve()!!
        val truth = Curve(440.0, KEYS.associateWith(::real))
        val off = KEYS.map { abs(1200 * log2(learned.f1(it) / truth.f1(it))) }
        println("PIANO learned curve off by median ${off.sorted()[44]} max ${off.max()}; stretch A0 ${learned.stretch(21)} C8 ${learned.stretch(108)}")
        assertTrue(off.sorted()[44] < 1.0); assertTrue(off.max() < 6.0)
        assertEquals(0.0, learned.stretch(69), 1e-6)
    }

    @Test fun twoStrikesThatDisagreeAreNotAccepted() {
        val s = sampler(48).hear(string(48, 0.0, 3.2, stiffness = 2e-4)).hear(string(48, 0.0, 3.2, stiffness = 6e-4))
        assertEquals(StringSampler.Step.DIFFERENT, s.step)
        assertEquals(StringSampler.Step.DONE, s.hear(string(48, 0.0, 3.2, stiffness = 6e-4)).step)
        assertEquals(6e-4, s.result!!.stiffness, 3e-5)
    }

    @Test fun theWrongKeyIsNotMeasured() {
        for (wrong in listOf(36, 60, 53)) { val s = sampler(48); repeat(2) { s.hear(string(wrong, 0.0, 3.2)) }; assertNotEquals(StringSampler.Step.DONE, s.step, "$wrong for 48") }
        val s = sampler(48); repeat(3) { s.hear(part(1.6, 3.0)) }; assertNull(s.result, "silence")
    }

    @Test fun thePitchCheckFindsHowFlatThePianoIs() {
        for (flat in listOf(0.0, -18.0, -60.0)) {
            val typical = Curve.typical(440.0); val check = PitchCheck(440.0)
            for (m in PitchCheck.NOTES) { assertEquals(m, check.next); string(m, flat + typical.stretch(m), 1.6).chunks().forEach(check::push) }
            assertNull(check.next)
            val v = PitchVerdict.of(check.heard, 440.0)!!
            println("PIANO pitch check $flat -> $v")
            assertEquals(flat, v.average, 2.5)
            assertEquals(mapOf(0.0 to PitchVerdict.Advice.READY, -18.0 to PitchVerdict.Advice.ROUGH_PASS_FIRST, -60.0 to PitchVerdict.Advice.FAR_OFF)[flat], v.advice)
        }
    }

    @Test fun thePitchCheckWaitsForTheRightKeyAndCanSkip() {
        val c = PitchCheck(440.0); val low = string(17 + 12, 0.0, 1.6)
        string(41, 0.0, 1.6).chunks().forEach(c::push); assertEquals(29, c.next, "an octave too high")
        low.chunks().forEach(c::push); assertEquals(40, c.next)
        c.skip(); assertEquals(50, c.next); assertNull(PitchVerdict.of(c.heard, 440.0))
    }

    @Test fun aPianoStandingAtFourHundredFortyOneIsOfferedIt() {
        val v = PitchVerdict.of(PitchCheck.NOTES.map { Heard(it, 4.3) }, 440.0)!!
        assertEquals(441.0, v.suggestedA4); assertNull(PitchVerdict.of(PitchCheck.NOTES.map { Heard(it, 0.4) }, 440.0)!!.suggestedA4)
    }

    @Test fun theOwnersPianoStandsOnItsOwnCurve() {
        // stiffness of its A strings from the recording; the curve then turns "+35 cents" at A7 into nearly nothing
        val curve = Curve(441.0, mapOf(21 to 5.0e-4, 33 to 1.95e-4, 45 to 1.97e-4, 57 to 2.48e-4, 69 to 7.1e-4, 81 to 2.52e-3, 91 to 5.5e-3))
        for ((name, at) in listOf("A1" to (6.0 to 8.2), "A2" to (9.1 to 11.0), "A3" to (11.9 to 13.9), "A4" to (14.6 to 16.4), "A5" to (17.1 to 18.0), "A6" to (19.4 to 20.4), "A7" to (24.0 to 24.9))) {
            val t = FreeTuner().apply { this.curve = curve }
            val got = part(at.first, at.second).chunks().map { t.push(it) }.last { it.cents != null && it.sounding }
            println("PIANO on its curve $name ${got.cents}"); assertEquals(name, Notes.name(got.midi!!)); assertEquals(0.0, got.cents!!, 8.0, name)
        }
    }

    @Test fun pianosAreSavedAndADamagedFileHurtsNoOther() {
        val dir = File.createTempFile("pianos", "").apply { delete() }
        try {
            val store = PianoStore(dir); assertEquals(emptyList(), store.all())
            val a = Piano("a", "Salon", a4Hz = 441.0, layout = StringLayout(27, 41), pitchCheck = listOf(Heard(29, -3.0), Heard(40, null)), createdAtMs = 1).with(Sample(69, 441.2, 7e-4, 3))
            val b = Piano("b", "É♯ \"x\"", PianoType.UPRIGHT, createdAtMs = 2)
            store.save(a); store.save(b); assertEquals(listOf(b, a), store.all())
            store.save(a.copy(name = "Living room")); assertEquals("Living room", store.all().last().name)
            File(dir, "b.json").writeText("{ half"); assertEquals(listOf("Living room"), store.all().map { it.name }); assertTrue(File(dir, "b.json").exists())
            store.delete("a"); assertEquals(emptyList(), store.all())
            assertFailsWith<IllegalArgumentException> { store.delete("../a") }
        } finally { dir.deleteRecursively() }
    }
}
