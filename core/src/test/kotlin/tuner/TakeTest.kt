package tuner

import java.io.File
import kotlin.math.*
import kotlin.test.*

class TakeTest {
    private val dir = File.createTempFile("take", "").apply { delete() }
    @AfterTest fun clean() { dir.deleteRecursively() }
    private val piano = Piano("p", "P", samples = Curve.SAMPLED.map { Sample(it, 1.0, 2e-4 * exp(0.05 * max(0, it - 45)), 0) })
    private val curve = piano.curve()!!
    private fun pair(m: Int, d: Double) = string(m, curve.stretch(m), 2.0).let { a -> val o = string(m, curve.stretch(m) + d, 2.0); FloatArray(a.size) { (a[it] + 0.7f * o[it]) / 2 } }

    @Test fun aTakeReplaysExactlyAsItWasShown() {
        val w = TakeWriter(dir); w.line(event = "start"); val shown = ArrayList<StringView>()
        for ((step, off) in listOf(PlanStep(60, 1, 3) to 0.0, PlanStep(60, 2, 3) to -6.0)) {
            val t = StringTuner(60, curve, step.byEar, 0.2); var last = t.view
            w.line(piano = piano, listening = Listening("string", 440.0, 60, step, step.byEar, 0.2))
            val x = pair(60, off); for (i in x.indices step 1024) { val s = x.copyOfRange(i, min(i + 1024, x.size)); w.sound(s); val v = t.push(s); if (v != last) { w.line(string = v); last = v; shown += v } }
            w.line(event = "mark: Wrong")
        }
        w.close(); assertNull(w.failure)
        val take = Take(dir); assertEquals(w.samples, take.sound.size.toLong()); assertEquals(2, take.parts.size)
        assertEquals(pair(60, 0.0)[30_000], take.sound[30_000], "not a bit is lost")
        val again = take.parts.flatMap { p -> var last: StringView? = null; take.replay(p).map { it.second }.filter { v -> (v != last && !(last == null && v == StringTuner(60, curve).view)).also { last = v } } }
        assertEquals(shown, again); assertEquals(shown, take.parts.flatMap { p -> p.shown.map { it.string!! } })
        assertEquals(-1, again.last().unison!!.side); assertEquals(2, take.lines.count { it.event == "mark: Wrong" })
    }

    @Test fun aTakeCutShortIsStillGood() {
        val w = TakeWriter(dir); w.line(event = "start"); repeat(100) { w.sound(FloatArray(1024) { it / 1024f }) }; w.line(event = "end"); w.close()
        File(dir, "sound.wav").let { it.writeBytes(it.readBytes().copyOf(44 + 4 * 50_000 + 3)) }; File(dir, "log.jsonl").appendText("""{"at":3,"ev""")
        val t = Take(dir); assertEquals(50_000, t.sound.size); assertEquals(listOf<String?>("start"), t.lines.map { it.event })
    }
}
