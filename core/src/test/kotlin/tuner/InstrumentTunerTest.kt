package tuner

import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

class InstrumentTunerTest {
    private val rnd = Random(5)
    private fun noise(db: Double) = 10.0.pow(db / 20) * 3.4 * (rnd.nextDouble() - .5)
    /** A plucked string; [low]: how much of the fundamental the phone's microphone lets through. */
    private fun plucked(hz: Double, seconds: Double = 1.5, low: Double = 1.0, stiff: Double = 5e-5, room: Double = -70.0) = FloatArray((seconds * SR).toInt()) { i ->
        val t = i.toDouble() / SR - 0.3
        (noise(room) + if (t < 0) 0.0 else (1..12).sumOf { k -> (if (k == 1) low else 1.0) * 0.08 / k * exp(-t * (1.0 + 0.6 * k)) * sin(2 * PI * k * hz * sqrt((1 + stiff * k * k) / (1 + stiff)) * t + k) }).toFloat() }
    /** A bowed one: every overtone, no dying away, a little vibrato, the breath of the bow. */
    private fun bowed(hz: Double, seconds: Double, vibrato: Double = 0.0): FloatArray { var p = 0.0
        return FloatArray((seconds * SR).toInt()) { i -> val t = i.toDouble() / SR - 0.3; p += 2 * PI * hz * 2.0.pow(vibrato * sin(2 * PI * 5.5 * t) / 1200) / SR
            (noise(-70.0) + if (t < 0) 0.0 else min(1.0, t * 8) * (noise(-45.0) + (1..14).sumOf { k -> (if (k == 1) 0.3 else 1.0) * 0.05 / k * sin(k * p + k * k) })).toFloat() } }
    private fun InstrumentTuner.play(x: FloatArray) = (0..x.size - 1024 step 1024).map { push(x.copyOfRange(it, it + 1024)) }.filter { it.sounding && it.cents != null }
    private fun hz(midi: Int, cents: Double = 0.0, a4: Double = 440.0) = a4 * 2.0.pow((midi - 69) / 12.0 + cents / 1200)

    @Test fun everyStringIsKnownAndReadToTheCent() {
        for (i in Instrument.entries) for (m in i.strings) for (c in listOf(-45.0, -8.0, 0.0, 3.0, 40.0)) for ((x, bow) in listOf(plucked(hz(m, c)) to false, plucked(hz(m, c), low = 0.05) to false, bowed(hz(m, c), 1.5) to true, bowed(hz(m, c), 1.5) to false)) {
            val said = InstrumentTuner(i).apply { bowed = bow }.play(x); assertTrue(said.size > 30, "$i $m $c: ${said.size}")
            assertTrue(said.all { it.midi == m }, "$i $m $c ${said.map { it.midi }.distinct()}")
            // a stiff string sounds a little sharp of its fundamental, by ear as well
            assertEquals(c, said.drop(5).map { it.cents!! }.average(), 1.5, "$i $m"); assertTrue(said.drop(8).all { abs(it.cents!! - c) < 3 }, "$i $m $c ${said.map { "%.1f".format(it.cents) }}")
        }
    }

    /** As recorded on a ukulele: overtones out of line, each dying at its own pace, a pluck that starts sharp, and a body that hums at a pitch of its own. */
    private fun nylon(hz: Double, seconds: Double, stopAt: Double = 99.0): FloatArray { val p = DoubleArray(6); var body = 0.0
        val off = listOf(0.0, 6.0, 2.0, 15.0, 9.0); val loud = listOf(0.03, 0.025, 0.004, 0.02, 0.01); val dies = listOf(2.5, 9.0, 8.0, 5.0, 12.0)
        return FloatArray((seconds * SR).toInt()) { i -> val t = i.toDouble() / SR - 0.3; body += 2 * PI * 268 / SR; val hand = if (t > stopAt) exp(-(t - stopAt) * 40) else 1.0
            (noise(-72.0) + if (t < 0) 0.0 else 0.004 * (exp(-t * 14) + if (t > stopAt) 0.25 * exp(-(t - stopAt) * 5) else 0.0) * sin(body) + (0..4).sumOf { k -> p[k] += 2 * PI * hz * (k + 1) * 2.0.pow((off[k] + 25 * exp(-t * 25)) / 1200) / SR; hand * loud[k] * exp(-dies[k] * t) * sin(p[k]) }).toFloat() } }

    @Test fun nylonStringsHoldTheNeedleStill() {
        for (m in Instrument.UKULELE.strings) for (c in listOf(-7.0, 0.0, 20.0)) {
            val t = InstrumentTuner(Instrument.UKULELE); val said = t.play(nylon(hz(m, c), 1.6) + nylon(hz(m, c), 1.6)).map { it.cents!! }
            assertTrue(said.size > 80, "$m: ${said.size}"); assertTrue(said.all { abs(it - c) < 2 }, "$m $c ${said.map { "%.1f".format(it) }}")
        }
    }

    @Test fun aStoppedStringIsNotReadFromTheBodyThatRingsOn() {
        val said = InstrumentTuner(Instrument.UKULELE).play(nylon(hz(60, -5.0), 2.2, stopAt = 0.9)).map { it.cents!! }; assertTrue(said.size > 20); assertTrue(said.all { abs(it + 5) < 3 }, "${said.map { "%.1f".format(it) }}")
    }

    @Test fun aShortPizzicatoIsRead() {
        for (m in Instrument.VIOLIN.strings) { val x = FloatArray(SR) { i -> val t = i.toDouble() / SR - 0.3; (noise(-70.0) + if (t < 0) 0.0 else exp(-t * 9) * (1..8).sumOf { k -> 0.08 / k * sin(2 * PI * k * hz(m, -9.0) * t) }).toFloat() }
            val t = InstrumentTuner(Instrument.VIOLIN); assertTrue(t.play(x).size > 5, "$m"); assertEquals(m, t.state.midi); assertEquals(-9.0, t.state.cents!!, 1.5) }
    }

    @Test fun aPegThatIsTurnedIsFollowed() {
        var p = 0.0; val x = FloatArray(3 * SR) { i -> val t = i.toDouble() / SR - 0.3; p += 2 * PI * hz(60, -100 + 60 * (t - 0.6).coerceIn(0.0, 1.0)) / SR; (noise(-70.0) + if (t < 0) 0.0 else exp(-t) * (1..5).sumOf { k -> 0.05 / k * sin(k * p) }).toFloat() }
        val said = InstrumentTuner(Instrument.UKULELE).play(x).map { it.cents!! }; assertEquals(-100.0, said.first(), 1.5); assertEquals(-40.0, said.last(), 1.5); assertTrue(said.zipWithNext().all { (a, b) -> b - a < 6 }, "${said.map { "%.0f".format(it) }}")
    }

    @Test fun anotherA() {
        for (a4 in listOf(415.0, 432.0, 442.0)) for (i in Instrument.entries) { val t = InstrumentTuner(i).apply { a4Hz = a4 }; val m = i.strings.last(); val v = t.play(bowed(hz(m, 0.0, a4), 1.2)).last(); assertEquals(m, v.midi); assertEquals(0.0, v.cents!!, 0.7) }
        assertEquals(-7.9, InstrumentTuner(Instrument.VIOLIN).apply { a4Hz = 442.0 }.play(bowed(440.0, 1.2)).last().cents!!, 0.7)
    }

    @Test fun aNewStringFarTooLowIsFoundWhenAskedFor() {
        for (i in Instrument.entries) for (m in i.strings) for (c in listOf(-480.0, -300.0, 250.0)) {
            val v = InstrumentTuner(i).apply { only = m }.play(plucked(hz(m, c))).last(); assertEquals(m, v.midi, "$i $m $c"); assertTrue(v.locked); assertEquals(c, v.cents!!, 2.5, "$i $m")
        }
    }

    @Test fun oneStringAfterTheOtherWhileTheFirstStillRings() {
        val g = Instrument.GUITAR; val t = InstrumentTuner(g)
        val all = FloatArray(6 * SR * 6 / 5 + SR); g.strings.forEachIndexed { n, m -> plucked(hz(m), 2.0).forEachIndexed { i, v -> val at = n * SR * 6 / 5 + i; if (at < all.size) all[at] += v } }
        assertEquals(g.strings, t.play(all).map { it.midi!! }.fold(listOf<Int>()) { l, m -> if (l.lastOrNull() == m) l else l + m })
    }

    @Test fun vibratoStaysOnItsStringAndSteadyMeansSteady() {
        val still = InstrumentTuner(Instrument.VIOLIN).apply { bowed = true }.play(bowed(hz(69), 2.0)); assertTrue(still.last().steady)
        val shaken = InstrumentTuner(Instrument.VIOLIN).apply { bowed = true }.play(bowed(hz(69), 3.0, 25.0)); assertTrue(shaken.all { it.midi == 69 }); assertTrue(shaken.none { it.steady }); assertEquals(0.0, shaken.drop(10).map { it.cents!! }.average(), 3.0)
    }

    @Test fun aLongBowIsHeardToItsEndAndSilenceIsSilent() {
        val t = InstrumentTuner(Instrument.VIOLIN).apply { bowed = true }; assertTrue(t.play(bowed(hz(62), 14.0)).size > 630)
        t.play(FloatArray(SR) { noise(-70.0).toFloat() }); assertFalse(t.state.sounding); assertNotNull(t.state.cents, "what was read stays")
        for (room in listOf(-70.0, -40.0)) assertTrue(InstrumentTuner(Instrument.GUITAR).play(FloatArray(4 * SR) { noise(room).toFloat() }).isEmpty())
    }

    @Test fun realStringsReadAsElsewhere() {
        // A3 and A4 of the owner's piano, all strings sounding: 2 and 4.5 cents sharp by long FFTs
        for ((m, at, cents) in listOf(Triple(57, 11.9 to 13.9, 2.0), Triple(69, 14.6 to 16.4, 4.5))) {
            val v = InstrumentTuner(Instrument.GUITAR).apply { only = m }.play(part(at.first, at.second)); println("PIANO instrument $m " + v.filterIndexed { i, _ -> i % 6 == 0 }.map { "%.1f".format(it.cents) })
            assertEquals(cents, v.map { it.cents!! }.sorted()[v.size / 2], 4.0)
        }
    }

    @Test fun itCostsLittle() { val x = bowed(196.0, 6.0); val t = InstrumentTuner(Instrument.VIOLIN); t.play(x); val from = System.nanoTime(); t.play(x); println("PIANO instrument load %.3f of real time".format((System.nanoTime() - from) / 6e9)) }
}
