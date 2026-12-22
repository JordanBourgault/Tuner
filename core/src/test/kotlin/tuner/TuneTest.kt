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
                val said = StringTuner(m, curve, true).hear(pair(m, d)).beating
                assertNotEquals(false, said, "$m, $d apart must never be called still")
                // seconds from beat to beat on the partial listened to; slower than the ring and nobody can tell
                val k = at.clavierhaus.claviertuner.measure.PartialMap.listening(m)
                val every = 1 / (curve.partialHz(m, k) * abs(2.0.pow(d / 1200) - 1))
                if (every < 1.5) assertEquals(true, said, "$m, $d apart, a beat every $every s")
            }
            val together = StringTuner(m, curve, true).hear(pair(m, 0.0)).beating
            // the lowest strings take so long to settle that saying nothing is right too
            if (m >= 36) assertEquals(false, together, "$m together") else assertNotEquals(true, together, "$m together")
            assertNull(StringTuner(m, curve, true).hear(pair(m, 0.0, 1.6)).beating, "too short to say")
        }
    }

    /** Two strings of a key, the second [off] from the first, sounding [gain] as loud. */
    private fun two(m: Int, first: Double, off: Double, gain: Float = 0.7f) = struck(m, first).let { a -> val o = struck(m, first + off); FloatArray(a.size) { (a[it] + gain * o[it]) / 2 } }

    @Test fun theSideOfABeatingStringIsNamed() {
        for (m in listOf(29, 36, 48, 60, 72, 84, 96)) for (d in listOf(-20.0, -6.0, -3.0, 3.0, 6.0, 20.0)) {
            val u = StringTuner(m, curve, true, 0.3).hear(two(m, 0.0, d)).unison!!
            assertEquals(sign(d).toInt(), u.side, "$m, $d"); assertEquals(abs(d), u.apart, if (m < 36) 1.2 else 0.9, "$m, $d")
        }
    }

    @Test fun theShortestStringsAreReadFarApartToo() { for (m in listOf(90, 96, 102, 106, 108)) for (d in listOf(-40.0, -35.0, -5.0, 5.0, 35.0, 40.0)) {
        val a = short(m, 0.0); val o = short(m, d); val u = StringTuner(m, curve, true, 0.0).hear(FloatArray(a.size) { (a[it] + 0.7f * o[it]) / 2 }).unison
        assertEquals(sign(d).toInt(), u?.side, "$m $d $u"); assertEquals(abs(d), u!!.apart, 1.0, "$m $d")
    } }

    @Test fun stringsTogetherAreCalledTogether() { for (m in listOf(29, 48, 60, 72, 84)) assertTrue(StringTuner(m, curve, true, 0.3).hear(two(m, 0.0, 0.0)).unison!!.together, "$m") }

    @Test fun aFirstStringThatSlippedALittleDoesNotTurnTheArrowRound() { for (slip in listOf(-2.0, 2.0)) for (d in listOf(-8.0, 8.0)) assertEquals(sign(d).toInt(), StringTuner(60, curve, true, 0.0).hear(two(60, slip, d)).unison!!.side, "$slip $d") }

    /** The owner's A's, each with a copy of itself a known way off. Harder than the wizard: all three strings sound, untuned, in both. */
    @Test fun onARealPianoTheArrowIsNeverTheWrongWayRound() {
        val c = Curve(441.1, KEYS.associateWith(::b)); var named = 0; var all = 0; val wrong = ArrayList<String>(); val seen = StringBuilder()
        for ((m, w) in listOf(33 to (6.45 to 9.2), 45 to (9.5 to 12.0), 57 to (12.35 to 14.7), 69 to (14.95 to 17.3), 81 to (17.55 to 19.6), 93 to (19.95 to 21.5))) {
            val t = FreeTuner().apply { curve = c; lockedMidi = m }; val lead = part(w.first - 0.6, w.second)
            val reference = (0 until lead.size - 1024 step 1024).map { t.push(lead.copyOfRange(it, it + 1024)) }.filter { it.sounding && it.fine }.map { it.cents!! }.sorted().let { it[it.size / 2] }
            val x = part(w.first, w.second)
            // its own strings may already stand apart; a copy no further off than that has no right answer
            val own = UnisonReader(m, c, reference).run { struck(); push(x); read() }; seen.append("[$m alone: $own] ")
            for (d in listOf(-20.0, -8.0, -4.0, 4.0, 8.0, 20.0)) if (own == null || own.side == 0 || abs(d) > 1.5 * own.apart) for (gain in listOf(0.4f, 0.7f, 1f)) {
                val r = 2.0.pow(d / 1200); val n = (x.size / max(r, 1.0)).toInt() - 700
                val both = FloatArray(n) { i -> val p = (i + 600) * r; val k = p.toInt(); val f = (p - k).toFloat(); x[i] + gain * (if (k + 1 < x.size) x[k] * (1 - f) + x[k + 1] * f else 0f) }
                val u = UnisonReader(m, c, reference).run { struck(); push(both); read() }
                all++; if (u != null && u.side != 0) named++
                seen.append("$m $d x$gain: ${u?.let { "%.1f/%d".format(it.apart, it.side) }}; ")
                if (u != null && (u.side == -sign(d).toInt() || u.together)) wrong += "$m $d x$gain $u"
            }
        }
        println("PIANO matched: side named $named of $all $seen"); assertEquals(emptyList(), wrong.toList()); assertTrue(named > all * 0.6, "$named of $all")
    }

    private fun mixed(vararg x: Pair<FloatArray, Float>) = FloatArray(x.minOf { it.first.size }) { i -> x.sumOf { (a, g) -> (a[i] * g).toDouble() }.toFloat() }

    @Test fun aFadingNoteStaysOnScreen() {
        for (m in listOf(41, 60, 72)) { // 25 dB softer than the other tests, over a steady room
            val r = java.util.Random(1); val x = struck(m, 0.0, 6.0); val y = FloatArray(x.size) { x[it] * 0.06f + (0.0001 * r.nextGaussian()).toFloat() }
            val t = StringTuner(m, curve); var shown = 0
            for (i in 0 until y.size - 1024 step 1024) if (t.push(y.copyOfRange(i, i + 1024)).tuning.let { it.sounding && it.cents != null }) shown++
            assertTrue(shown * 1024.0 / SR > 3.5, "$m shown for ${shown * 1024.0 / SR} s")
        }
    }

    @Test fun aCreakOfTheLeverDoesNotWipeTheReading() {
        val t = StringTuner(60, curve); val x = struck(60, 3.0, 4.0); val r = java.util.Random(2)
        for (i in 0 until SR / 50) x[3 * SR + i] += (0.25 * r.nextGaussian() * exp(-i / 200.0)).toFloat() // a click well over the fading string
        for (i in 0 until x.size - 1024 step 1024) { val v = t.push(x.copyOfRange(i, i + 1024)); if (i > SR) { assertEquals(3.0, v.tuning.cents!!, 1.0); assertTrue(v.tuning.sounding) } }
        assertEquals(1, t.view.tuning.strikes)
    }

    @Test fun aStrikeWithNoAnswerDoesNotKeepTheOldOne() {
        val t = StringTuner(60, curve, true, 0.0); t.hear(two(60, 0.0, -9.0)); assertEquals(-1, t.view.unison!!.side); assertFalse(t.view.unisonOld)
        val r = java.util.Random(3); t.hear(FloatArray(SR * 2) { if (it < SR / 2) 0f else (0.05 * r.nextGaussian() * exp(-(it - SR / 2) / 40000.0)).toFloat() }) // a clatter
        assertTrue(t.view.unison == null || !t.view.tuning.sounding || t.view.unisonOld)
    }

    @Test fun aThirdStringIsNoticedAndNoSideIsNamed() {
        val u = StringTuner(72, curve, true, 0.0).hear(mixed(struck(72, 0.0) to .4f, struck(72, 8.0) to .3f, struck(72, -15.0) to .3f)).unison!!
        assertTrue(u.another); assertEquals(0, u.side); assertFalse(u.together)
        for (d in listOf(-15.0, -5.0, 5.0, 15.0)) assertFalse(StringTuner(72, curve, true, 0.0).hear(two(72, 0.0, d)).unison!!.another, "$d")
    }

    @Test fun aStringThatBeatsByItselfIsLearnedAndSetAside() {
        fun first() = mixed(struck(84, 0.0) to .6f, struck(84, -2.5) to .3f)
        val alone = StringTuner(84, curve); repeat(4) { alone.hear(first()) }; assertEquals(-2.5, alone.ownBeat!!, 0.5)
        val plain = StringTuner(84, curve); repeat(4) { plain.hear(struck(84, 0.0)) }; assertNull(plain.ownBeat)
        val u = StringTuner(84, curve, true, 0.0, -2.5).hear(mixed(first() to .5f, struck(84, -6.0) to .2f)).unison!!
        assertEquals(-1, u.side); assertEquals(6.0, u.apart, 0.8)
    }

    @Test fun matchingIsFollowedFromStrikeToStrikeAndNeverJudged() {
        val t = StringTuner(60, curve, true, 0.0); for (d in listOf(-40.0, -12.0, -5.0)) t.hear(two(60, 0.0, d))
        assertEquals(2, t.view.trail.size); assertEquals(-12.0, t.view.trail.last(), 1.0); assertEquals(null, t.view.hint); assertEquals(Phase.TUNE, t.view.phase)
        assertNull(StringTuner(60, curve, true, null).hear(two(60, 0.0, -5.0)).unison, "nothing to compare with")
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
