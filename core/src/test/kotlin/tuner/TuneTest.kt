package tuner

import tuner.StringTuner.Hint
import tuner.StringTuner.Phase
import java.io.File
import kotlin.math.*
import kotlin.test.*

private fun b(m: Int) = 2e-4 * exp(0.05 * max(0, m - 45))
private val curve = Curve(440.0, KEYS.associateWith(::b))

/** One string standing [off] cents from its place on the curve, struck and left to ring for [seconds]. */
private fun struck(m: Int, off: Double, seconds: Double = 2.6) = string(m, curve.stretch(m) + off, seconds, stiffness = b(m))
/** The same, dying away in a fifth of a second as the top octaves do. */
private fun short(m: Int, off: Double) = struck(m, off, 1.2).also { x -> for (i in x.indices) { val t = i / SR.toDouble() - 0.4; if (t > 0) x[i] = (x[i] * exp(-t / 0.2)).toFloat() + (0.0002 * sin(i * 12.9898 * i)).toFloat() } }
private fun StringTuner.hear(x: FloatArray): StringView { for (i in x.indices step 700) push(x.copyOfRange(i, min(i + 700, x.size))); return view }

class TuneTest {
    @Test fun aStringIsReadyOnlyAfterFirmBlowsAndASecondLook() {
        for (m in listOf(23, 36, 48, 60, 72, 80)) {
            val t = StringTuner(m, curve)
            assertEquals(Phase.TUNE, t.hear(struck(m, -12.0)).phase, "$m"); assertEquals(-12.0, t.view.tuning.cents!!, 0.7, "$m")
            assertEquals(Phase.BLOWS, t.hear(struck(m, 0.5)).phase, "$m"); assertEquals(0, t.view.blows)
            t.hear(struck(m, 0.5, 1.0)); assertEquals(1, t.view.blows, "$m"); assertEquals(Phase.BLOWS, t.view.phase)
            assertEquals(Phase.READY, t.hear(struck(m, 0.5)).phase, "$m")
        }
    }

    @Test fun aStringThatSlipsUnderTheBlowsGoesBack() {
        val t = StringTuner(60, curve); t.hear(struck(60, 0.0)); t.hear(struck(60, -1.0, 1.0)); t.hear(struck(60, -4.0))
        assertEquals(Phase.TUNE, t.view.phase); assertEquals(Hint.MOVED, t.view.hint)
        t.hear(struck(60, 0.0)); assertEquals(null, t.view.hint); t.hear(struck(60, 0.0, 1.0)); assertEquals(Phase.READY, t.hear(struck(60, 0.0)).phase)
        assertEquals(Phase.TUNE, t.hear(struck(60, 5.0)).phase, "ready is not for ever")
    }

    @Test fun theTopOctavesAreDecidedByStrikesThatAgree() {
        for (m in listOf(96, 100, 105, 108)) {
            val t = StringTuner(m, curve); repeat(3) { t.hear(short(m, -14.0)) }
            assertEquals(Phase.TUNE, t.view.phase, "$m"); assertEquals(-14.0, t.view.tuning.cents!!, 2.0, "$m")
            var n = 0; while (t.view.phase != Phase.READY && n < 8) { t.hear(short(m, 1.0)); n++ }
            assertTrue(n in 4..7, "$m ready after $n strikes")
        }
    }

    @Test fun theUserIsWarned() {
        val stuck = StringTuner(55, curve); repeat(5) { stuck.hear(struck(55, -9.0, 1.9)) }; assertEquals(null, stuck.view.hint)
        stuck.hear(struck(55, -9.0, 1.9)); assertEquals(Hint.STUCK, stuck.view.hint)
        assertEquals(null, stuck.hear(struck(55, -6.0, 1.9)).hint, "it moved after all")
        assertEquals(Hint.TOO_SHARP, StringTuner(55, curve).hear(struck(55, 40.0)).hint)
        val wrong = StringTuner(55, curve); repeat(8) { wrong.hear(struck(57, 0.0, 1.0)) }; assertEquals(Hint.NOT_HEARD, wrong.view.hint)
    }

    @Test fun aFarFlatA0IsHeardAndBroughtUp() {
        val t = StringTuner(21, curve); assertEquals(-50.0, t.hear(struck(21, -50.0)).tuning.cents!!, 1.5); assertEquals(Phase.BLOWS, t.hear(struck(21, 0.0)).phase)
    }

    @Test fun beatingIsHeardWhenTwoStringsDiffer() {
        fun pair(m: Int, d: Double, s: Double = 3.4) = struck(m, 0.0, s).let { a -> val o = struck(m, d, s); FloatArray(a.size) { (a[it] + 0.8f * o[it]) / 2 } }
        for (m in listOf(29, 36, 41, 48, 54, 60, 66, 72, 80)) {
            for (d in listOf(-9.0, 1.0, 2.0, 3.0, 6.0, 12.0, 18.0)) {
                val said = StringTuner(m, curve).hear(pair(m, d)).beating
                assertNotEquals(false, said, "$m, $d apart must never be called still")
                // seconds from beat to beat on the partial listened to; slower than the ring and nobody can tell
                val k = at.clavierhaus.claviertuner.measure.PartialMap.listening(m)
                val every = 1 / (curve.partialHz(m, k) * abs(2.0.pow(d / 1200) - 1))
                if (every < 1.5) assertEquals(true, said, "$m, $d apart, a beat every $every s")
            }
            val together = StringTuner(m, curve).hear(pair(m, 0.0)).beating
            // the lowest strings take so long to settle that saying nothing is right too
            if (m >= 36) assertEquals(false, together, "$m together") else assertNotEquals(true, together, "$m together")
            assertNull(StringTuner(m, curve).hear(pair(m, 0.0, 1.6)).beating, "too short to say")
        }
    }

    @Test fun thePlanCoversEveryStringOnceAndMutesTheRightOnes() {
        val l = StringLayout(28, 40); val plan = tuningPlan(l)
        assertEquals(KEYS.toSet(), plan.map { it.midi }.toSet()); assertEquals(8 + 2 * 12 + 3 * 68, plan.size); assertEquals(plan.size, plan.toSet().size)
        assertEquals(41, plan.first().midi); assertEquals(21, plan.last().midi)
        assertEquals(listOf(Wedge.BETWEEN_CENTRE_AND_RIGHT, Wedge.RIGHT_OF_KEY, Wedge.NONE), plan.take(3).map { it.wedge })
        assertEquals(listOf(Wedge.RIGHT_OF_KEY, Wedge.NONE), plan.filter { it.midi == 35 }.map { it.wedge }); assertEquals(listOf(Wedge.NONE), plan.filter { it.midi == 21 }.map { it.wedge })
        assertTrue(plan.filter { it.string == 1 }.none { it.byEar })
    }

    @Test fun progressSkipsRedoesAndResumes() {
        val plan = tuningPlan(StringLayout()); fun at(m: Int, s: Int) = plan.first { it.midi == m && it.string == s }
        var r = TuningRun(0); assertEquals(plan[0], r.resume(plan))
        for (s in plan.take(3)) r = r.with(s, if (s.byEar) Outcome.BY_EAR else Outcome.TUNED, 0.2, 1)
        assertEquals(setOf(41), r.keysDone(plan)); assertEquals(at(42, 1), r.resume(plan))
        r = r.with(at(42, 1), Outcome.SKIPPED, null, 2); assertEquals(at(43, 1), r.next(plan, at(42, 1))); assertEquals(3, r.skipped(plan).size)
        r = r.with(at(60, 1), Outcome.TUNED, 0.0, 3); assertEquals(at(60, 2), r.resume(plan), "goes on where the user jumped to")
        r = r.with(at(41, 1), Outcome.TUNED, 0.0, 4); assertNull(r.of(at(41, 2)), "its other strings must be matched again"); assertEquals(at(41, 2), r.resume(plan))
        for (s in plan) if (r.of(s) == null) r = r.with(s, Outcome.TUNED, 0.0, 5)
        assertNull(r.next(plan, plan.last())); assertEquals(87, r.keysDone(plan).size)
    }

    @Test fun runsAreSavedAndPianosFromBeforeThemStillOpen() {
        val dir = File.createTempFile("runs", "").apply { delete(); mkdirs() }
        try {
            File(dir, "old.json").writeText("""{"id":"old","name":"Before","type":"GRAND","a4Hz":441.0,"layout":{"lastSingle":28,"lastDouble":40},"pitchCheck":[],"samples":[],"createdAtMs":1,"format":1}""")
            val old = PianoStore(dir).all().single(); assertNull(old.run)
            val step = tuningPlan(old.layout).first(); val p = old.with(TuningRun(5)).let { it.with(it.run!!.with(step, Outcome.TUNED, -0.3, 6)) }
            PianoStore(dir).save(p); assertEquals(p, PianoStore(dir).all().single()); assertEquals(1, p.runs.size)
            val ended = p.with(p.run!!.copy(endedAtMs = 9)); assertNull(ended.run); assertEquals(2, ended.with(TuningRun(10)).runs.size)
        } finally { dir.deleteRecursively() }
    }
}
