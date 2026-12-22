package tuner

import at.clavierhaus.claviertuner.tuning.Notes
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
import kotlin.random.Random
import kotlin.test.*

const val SR = 48_000

/** The owner's grand, every A from A0 to A7, all strings sounding, phone recording. Not published: without it these tests are skipped. */
val piano: FloatArray by lazy {
    val file = FreeTunerTest::class.java.getResourceAsStream("/a-notes.wav")
    org.junit.Assume.assumeNotNull(file)
    val b = file!!.readBytes()
    val s = ByteBuffer.wrap(b, 44, b.size - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    FloatArray(s.remaining()) { s.get(it) / 32768f }
}
fun part(from: Double, to: Double) = piano.copyOfRange((from * SR).toInt(), (to * SR).toInt())

/** Every state shown while [x] plays, with its time. */
private fun FreeTuner.play(x: FloatArray): List<Pair<Double, Tuning>> =
    (0..x.size - 1024 step 1024).map { (it + 1024.0) / SR to push(x.copyOfRange(it, it + 1024)) }

fun string(midi: Int, cents: Double, seconds: Double, a4: Double = 440.0, stiffness: Double? = null): FloatArray {
    val f1 = a4 * 2.0.pow((midi - 69) / 12.0 + cents / 1200); val b = stiffness ?: (2e-4 * exp(0.05 * max(0, midi - 45))); val rnd = Random(midi)
    val ks = (1..(if (midi < 50) 16 else if (midi < 80) 7 else 3)).filter { it * f1 < 18000 }
    return FloatArray((seconds * SR).toInt()) { i -> val t = i.toDouble() / SR - 0.4
        (0.0003 * (rnd.nextDouble() - .5) + if (t < 0) 0.0 else ks.sumOf { k -> 0.05 / k * exp(-t * (0.5 + 0.1 * k)) * sin(2 * PI * k * f1 * sqrt((1 + b * k * k) / (1 + b)) * t) }).toFloat() }
}

class FreeTunerTest {
    @Test fun theOwnersPianoIsNamedNoteByNote() {
        val shown = FreeTuner().play(piano).filter { it.second.sounding && it.second.cents != null }
        val order = shown.map { it.second.midi!! }.fold(listOf<Int>()) { l, m -> if (l.lastOrNull() == m) l else l + m }
        for (m in shown.map { it.second.midi!! }.distinct()) println("PIANO " + Notes.name(m) + " " + shown.filter { it.second.midi == m }.let { l -> "%.1f-%.1fs cents %.1f fine %d steady %d".format(l.first().first, l.last().first, l.map { it.second.cents!! }.sorted()[l.size / 2], l.count { it.second.fine }, l.count { it.second.steady }) })
        // A0 stands more than 50 cents flat, so by ear or by app it is nearer G#0: only a lock can know better
        assertEquals(listOf("G#0", "A1", "A2", "A3", "A4", "A5", "A6", "A7"), order.map(Notes::name))
    }

    @Test fun theOwnersPianoReadsAsAnIndependentAnalysisReadsIt() {
        // cents of the first partial from long FFTs in Python, away from the engine
        for ((name, at, cents) in listOf(Triple("A1", 6.0 to 8.2, -9.0), Triple("A3", 11.9 to 13.9, 2.0), Triple("A4", 14.6 to 16.4, 4.5), Triple("A5", 17.1 to 18.0, 9.0), Triple("A6", 19.4 to 20.4, 16.0), Triple("A7", 24.0 to 24.9, 35.0))) {
            val got = FreeTuner().play(part(at.first, at.second)).map { it.second }.last { it.cents != null && it.sounding }
            println("PIANO alone $name ${got.cents} fine=${got.fine}")
            assertEquals(name, got.midi?.let(Notes::name)); assertEquals(cents, got.cents!!, 4.0, name)
        }
    }

    @Test fun lockedOnA0ItFindsTheStringThatIsFarFlat() {
        val t = FreeTuner().apply { lockedMidi = 21 }
        val got = t.play(part(3.0, 5.2)).last { it.second.cents != null }.second
        println("PIANO locked A0 ${got.cents} fine=${got.fine}")
        assertEquals(21, got.midi); assertEquals(-62.0, got.cents!!, 5.0)
    }

    @Test fun lockedItIgnoresOtherNotes() {
        val t = FreeTuner().apply { lockedMidi = 60 }
        assertTrue(t.play(part(12.0, 16.4)).all { it.second.midi == 60 && it.second.cents == null })
    }

    @Test fun silenceNamesNothing() = assertNull(FreeTuner().play(part(1.6, 3.0)).last().second.midi)

    @Test fun everyKeyReadsWithinHalfACent() {
        val off = (21..103).toList().parallelStream().map { m ->
            val c = if (m % 2 == 0) -23.4 else 11.7
            val s = FreeTuner().play(string(m, c, 2.6)).last().second
            if (s.midi != m || s.cents == null || abs(s.cents!! - c) > 0.5) "${Notes.name(m)}: ${s.midi?.let(Notes::name)} ${s.cents}" else ""
        }.toList().filter { it.isNotEmpty() }
        assertTrue(off.isEmpty(), "$off")
    }

    @Test fun aStillStringBecomesSteadyAndAMovingOneDoesNot() {
        assertTrue(FreeTuner().play(string(57, 3.0, 2.8)).last().second.steady)
        val beating = string(57, 0.0, 2.8).let { a -> val b = string(57, 9.0, 2.8); FloatArray(a.size) { a[it] + b[it] } }
        assertFalse(FreeTuner().play(beating).last().second.steady)
    }

    @Test fun aSoftNoteUnderARingingOneIsStillFollowed() {
        val a = string(57, 0.0, 4.0); val b = string(64, 0.0, 3.0)
        val x = FloatArray(a.size) { a[it] * 0.5f + if (it >= SR) b[it - SR] * 0.9f else 0f }
        assertEquals(64, FreeTuner().play(x).last().second.midi)
    }

    @Test fun quickNotesAreEachNamed() {
        val scale = listOf(60, 62, 64, 65, 67, 69, 71, 72)
        val x = FloatArray((SR * (0.6 * scale.size + 1)).toInt())
        scale.forEachIndexed { n, m -> val s = string(m, 0.0, 1.0); for (i in s.indices) { val at = (n * 0.6 * SR).toInt() + i; if (at < x.size) x[at] += s[i] * if (i > SR * 0.95) 0f else 1f } }
        val named = FreeTuner().play(x).mapNotNull { it.second.midi }.fold(listOf<Int>()) { l, m -> if (l.lastOrNull() == m) l else l + m }
        assertEquals(scale, named)
    }

    @Test fun a4MovesTheTargets() =
        assertEquals(-7.85, FreeTuner().apply { a4Hz = 442.0 }.play(string(64, 0.0, 2.6)).last().second.cents!!, 0.5)

    @Test fun itIsFarFasterThanRealTime() {
        FreeTuner().play(piano); val t = System.nanoTime(); FreeTuner().play(piano)
        val load = (System.nanoTime() - t) / 1e9 / (piano.size.toDouble() / SR); println("PIANO load ${"%.3f".format(load)} of real time"); assertTrue(load < 0.1, "$load")
    }
}
