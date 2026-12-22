package tuner

import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

/** One string by itself: the needle must stand as still as the string does. */
class LoneStringTest {
    private val curve = Curve.typical(440.0)
    private val rnd = Random(3)
    /** [cents] over time; [fades]: overtones that die away in two parts, against each other, and so vanish for a moment. The damper falls at [damper]. */
    private fun sound(m: Int, seconds: Double, fades: Set<Int> = emptySet(), damper: Double = 99.0, cents: (Double) -> Double): FloatArray {
        val f = curve.f1(m); val ks = (1..9).filter { it * f < 12000 }; val b = 1.3 * 2e-4 * exp(0.05 * max(0, m - 45)); val phase = DoubleArray(10)
        return FloatArray((seconds * SR).toInt()) { i -> val t = i.toDouble() / SR - 0.4; val bend = 2.0.pow(cents(t) / 1200)
            var v = 0.0002 * (rnd.nextDouble() - .5)
            for (k in ks) { phase[k] += 2 * PI * k * f * sqrt((1 + b * k * k) / (1 + b)) * bend / SR; if (t >= 0) {
                val a = if (k in fades) exp(-2.6 * t) - 0.12 * exp(-0.25 * t) else exp(-t * (0.5 + 0.1 * k)); v += 0.05 / k * a * exp(-max(0.0, t - damper) * 30) * sin(phase[k] + (if (k in fades) 0.05 * sin(6 * t) else 0.0)) } }
            v.toFloat() }
    }
    private fun StringTuner.play(x: FloatArray) = (0..x.size - 1024 step 1024).map { (it + 1024.0) / SR - 0.4 to push(x.copyOfRange(it, it + 1024)) }
    private fun List<Pair<Double, StringView>>.shown(from: Double, to: Double) = filter { it.first in from..to && it.second.tuning.sounding }.map { it.second.tuning.cents!! }

    @Test fun anOvertoneThatFadesDoesNotMoveTheNeedle() {
        for (m in listOf(28, 41, 48, 60, 72)) {
            val main = at.clavierhaus.claviertuner.measure.PartialMap.listening(m)
            val c = StringTuner(m, curve).play(sound(m, 3.6, setOf(main, main + 1)) { 0.0 }).shown(0.35, 3.0)
            assertTrue(c.size > 100, "$m: ${c.size}")
            assertTrue(c.max() - c.min() < 1.6, "$m from ${c.min()} to ${c.max()}")
        }
    }

    @Test fun itIsRightFromTheStartOfTheNextStrike() {
        for (m in listOf(36, 48, 60, 72, 84, 93)) {
            val t = StringTuner(m, curve); val settled = t.play(sound(m, 2.2) { -9.0 }).shown(0.6, 1.6); val c = t.play(sound(m, 1.6) { -9.0 }).filter { it.first > 0.02 && it.second.tuning.sounding }
            assertTrue(c.first().first < 0.32, "$m first at ${c.first().first}"); assertTrue(c.all { abs(it.second.tuning.cents!! - settled.average()) < 1.2 }, "$m ${c.map { "%.1f".format(it.second.tuning.cents) }}")
        }
    }

    @Test fun theDamperDoesNotMoveTheNeedle() {
        for (m in listOf(36, 48, 60, 72)) {
            val all = StringTuner(m, curve).play(sound(m, 3.4, damper = 1.8) { 0.0 }); val before = all.shown(0.6, 1.7).average()
            assertTrue(all.filter { it.first > 1.8 }.all { abs(it.second.tuning.cents!! - before) < 1.0 }, "$m"); assertFalse(all.last().second.tuning.sounding)
        }
    }

    @Test fun turningTheLeverIsFollowedAtOnce() {
        for (m in listOf(36, 48, 60, 72, 84)) {
            // from 30 cents flat up to its place within half a second
            val all = StringTuner(m, curve).play(sound(m, 3.0) { t -> -30 + 30 * ((t - 1) / 0.5).coerceIn(0.0, 1.0) }); val end = all.shown(1.9, 2.3).average()
            for ((t, v) in all) if (t in 1.05..1.5) { val now = end - 30 + 60 * (t - 1); assertTrue(v.tuning.cents!! in now - 14..now + 3, "$m at $t: ${v.tuning.cents} for $now") }
            assertEquals(end, all.first { it.first > 1.75 }.second.tuning.cents!!, 1.0, "$m")
        }
    }

    @Test fun itCostsLittle() {
        for (m in listOf(21, 48, 72, 93)) { val x = sound(m, 6.0) { 0.0 }; val t = StringTuner(m, curve); t.play(x); val from = System.nanoTime(); t.play(x); println("PIANO lone $m load %.3f of real time".format((System.nanoTime() - from) / 6e9)) }
    }
}
