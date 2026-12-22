package tuner

import tuner.StringTuner.Hint
import tuner.StringTuner.Phase
import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

private fun b(m: Int) = 2e-4 * exp(0.05 * max(0, m - 45))
/** An ordinary curve, as when nothing has been measured, over strings that are not quite ordinary. */
private val typical = Curve.typical(440.0)
private fun key(m: Int, vararg cents: Double, seconds: Double = 2.2): FloatArray {
    val all = cents.map { string(m, typical.stretch(m) + it, seconds, stiffness = b(m)) }
    return FloatArray(all[0].size) { i -> all.sumOf { it[i].toDouble() }.toFloat() / all.size }
}
private fun StringTuner.hear(x: FloatArray): StringView { for (i in 0 until x.size - 1024 step 1024) push(x.copyOfRange(i, i + 1024)); return view }

class RoughTest {
    @Test fun aFlatStringIsBroughtUpPastItsPlace() {
        for (m in listOf(24, 36, 48, 60, 72, 84, 96, 103)) {
            val share = Raise.share(m, StringLayout()); val t = StringTuner(m, typical, raise = Raise(share, listOf(-70.0, -80.0, -90.0)))
            val far = t.hear(key(m, -85.0)); assertEquals(-85.0, far.found!!, 6.0, "$m"); val aim = share * 82
            assertEquals(aim, far.aim, 1.5, "$m"); assertEquals(-85 - aim, far.tuning.cents!!, 6.0, "$m"); assertEquals(Phase.TUNE, far.phase); assertNull(far.hint, "$m")
            assertEquals(Phase.TUNE, t.hear(key(m, -40.0)).phase); assertEquals(aim, t.view.aim, 1.5, "the aim stays")
            assertEquals(Phase.READY, t.hear(key(m, aim)).phase, "$m, no blows asked")
            t.hear(key(m, aim + 28)); assertEquals(Phase.TUNE, t.view.phase); assertEquals(Hint.TOO_SHARP, t.view.hint)
        }
    }

    @Test fun aStringThreeSemitonesFlatIsFoundButNotPulledPastItsPlace() {
        for (m in listOf(24, 36, 48, 60, 72, 84, 96, 103)) for (d in listOf(-200.0, -290.0)) {
            val v = StringTuner(m, typical, raise = Raise(0.25, listOf(d + 10, d - 10))).hear(key(m, d))
            assertEquals(d, v.found!!, 8.0, "$m"); assertEquals(0.0, v.aim); assertNull(v.hint, "$m $d")
        }
    }

    @Test fun theAimFollowsWhatIsFoundAndHasALimit() {
        assertEquals(20.0, Raise(0.25, listOf(-80.0, -70.0, -90.0)).aim(-80.0), 1e-9)
        assertEquals(20.0, Raise(0.25, listOf(-80.0, -80.0, -80.0)).aim(-300.0), 1e-9, "one odd string does not decide")
        assertEquals(0.0, Raise(0.30, listOf(-250.0)).aim(-250.0), 1e-9, "a second pass follows"); assertEquals(27.0, Raise(0.30).aim(-90.0), 1e-9); assertEquals(30.0, Raise(0.5).aim(-90.0), 1e-9); assertEquals(-10.0, Raise(0.30).aim(90.0), 1e-9); assertEquals(0.0, Raise(0.3).aim(null), 1e-9)
        assertEquals(20.0, Raise(0.25, listOf(-80.0), known = -80.0).aim(15.0), 1e-9, "tuned once already: what it was before counts")
        assertTrue(Raise.share(30, StringLayout()) < Raise.share(60, StringLayout())); assertTrue(Raise.share(60, StringLayout()) < Raise.share(90, StringLayout()))
    }

    @Test fun theOtherStringsAreFoundHoweverFarOff() {
        for (m in listOf(32, 40, 47, 48, 55, 62, 70, 72, 80, 88, 96)) for (d in listOf(-180.0, -120.0, -60.0, -25.0, 25.0, 70.0)) {
            val v = StringTuner(m, typical, true, 15.0, raise = Raise(0.25)).hear(key(m, 15.0, 15.0 + d)).unison
            assertNotNull(v, "$m $d"); assertEquals(sign(d).toInt(), v.side, "$m $d $v"); assertEquals(abs(d), v.apart, 5.0, "$m $d")
        }
        for (m in listOf(32, 48, 62, 80, 96)) { val v = StringTuner(m, typical, true, 15.0, raise = Raise(0.25)).hear(key(m, 15.0, 16.0)).unison!!; assertTrue(v.apart < 5, "$m $v") }
    }

    @Test fun theKeyBesideItIsNoticed() {
        val near = listOf(-60.0, -50.0, -55.0)
        assertEquals(Hint.ODD_KEY, StringTuner(60, typical, raise = Raise(0.25, near)).hear(key(59, -55.0)).hint)
        assertNull(StringTuner(60, typical, raise = Raise(0.25, near)).hear(key(60, -80.0)).hint)
    }

    @Test fun thePitchCheckHearsAPianoLongForgotten() {
        for (base in listOf(-60.0, -150.0, -230.0)) {
            val r = Random(4); val c = PitchCheck(440.0); var tries = 0
            while (c.next != null && tries++ < 14) { val m = c.next!!; val x = key(m, *DoubleArray(3) { base + r.nextDouble(-18.0, 18.0) }, seconds = 1.8); for (i in 0 until x.size - 1024 step 1024) c.push(x.copyOfRange(i, i + 1024)) }
            assertNull(c.next, "$base: ${c.heard}"); val v = PitchVerdict.of(c.heard, 440.0)!!; assertEquals(base, v.average, 12.0)
            assertEquals(if (base > -100) PitchVerdict.Advice.FAR_OFF else PitchVerdict.Advice.VERY_FAR_OFF, v.advice); assertTrue(v.lowA4!! in 415.0..430.0)
        }
        assertNull(PitchVerdict.of(PitchCheck.NOTES.map { Heard(it, -20.0) }, 440.0)!!.lowA4)
    }

    @Test fun farFlatStringsCanStillBeMeasured() {
        for (m in listOf(24, 48, 60, 84, 91)) { val s = StringSampler(m, 440.0); repeat(3) { val x = key(m, -190.0, seconds = 3.0); for (i in 0 until x.size - 1024 step 1024) s.push(x.copyOfRange(i, i + 1024)) }; assertEquals(b(m), s.result!!.stiffness, 0.05 * b(m), "$m") }
    }

    @Test fun aPianoMeasuredFarFlatGetsTheCurveItWillHaveAtPitch() {
        fun piano(off: Double, stiffer: Double) = Piano("p", "p", samples = Curve.SAMPLED.map { Sample(it, typical.f1(it) * 2.0.pow(off / 1200), b(it) * stiffer, 0) })
        val right = piano(0.0, 1.0).curve()!!
        // the same strings slack: stiffness counts for more as the tension, which goes with the pitch squared, falls
        val far = piano(-150.0, 2.0.pow(2 * 150.0 / 1200)).curve()!!; for (m in KEYS) assertEquals(right.f1(m), far.f1(m), 1e-6 * right.f1(m), "$m")
        val near = piano(-42.0, 1.0).curve()!!; for (m in KEYS) assertEquals(right.f1(m), near.f1(m), 1e-9, "one not far off is taken as measured, $m")
    }

    @Test fun aRoughPassIsPlannedRememberedAndLearnsAsItGoes() {
        val plan = tuningPlan(StringLayout(), Pass.ROUGH); assertEquals(KEYS.toList(), plan.map { it.midi }.distinct()); assertEquals(tuningPlan(StringLayout()).toSet(), plan.toSet())
        var p = Piano("s", "Sister", pitchCheck = PitchCheck.NOTES.map { Heard(it, -80.0) }).with(TuningRun(1, pass = Pass.ROUGH))
        assertEquals(plan, p.plan); assertNull(p.curve()); assertEquals(8.0, p.raise(21).aim(null), 1e-9, "the pitch check to begin with")
        for (m in 21..24) p = p.with(p.run!!.with(plan.first { it.midi == m && it.string == 1 }, Outcome.TUNED, 5.0, 2, found = -90.0))
        assertEquals(listOf(-90.0, -90.0, -90.0, -90.0), p.raise(25).nearby); assertEquals(-90.0, p.raise(24).known)
        assertEquals(Pass.FINE, TuningRun(0).pass)
    }
}
