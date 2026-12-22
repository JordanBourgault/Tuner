package stress
import at.clavierhaus.claviertuner.measure.*
import at.clavierhaus.claviertuner.settings.TunerSettings
import at.clavierhaus.claviertuner.tuning.*
import java.util.stream.IntStream
import kotlin.math.*
import kotlin.random.Random
import kotlin.test.Test

const val SR = 48_000
fun c2r(c: Double) = 2.0.pow(c / 1200)
fun cents(a: Double, b: Double) = 1200 * ln(a / b) / ln(2.0)
fun nominal(m: Int, a4: Double = 440.0) = a4 * 2.0.pow((m - 69) / 12.0)
/** Two pianos whose B is NOT of the engine's own curve form: ln-linear per section, with a break. */
class Piano(val name: String, val lowB: Double, val jump: Double, val scatter: Double) {
    private val r = Random(7).let { rnd -> DoubleArray(128) { exp(scatter * (rnd.nextDouble() * 2 - 1)) } }
    fun b(m: Int) = r[m] * if (m < 44) lowB * exp(0.035 * (43 - m)) else lowB * jump * exp(0.075 * (m - 44))
}
val good = Piano("even grand", 1.4e-4, 0.95, 0.03)
val poor = Piano("uneven small upright", 2.2e-4, 0.6, 0.12)
/** One struck string: weak fundamental in the bass, few partials on top, higher partials decaying faster, room noise at [snrDb] below the peak rms. */
fun strike(m: Int, f1: Double, b: Double, snrDb: Double, seconds: Double, seed: Int = m): FloatArray {
    val n = (seconds * SR).toInt(); val at = (0.3 * SR).toInt(); val out = DoubleArray(n)
    val f0 = f1 / sqrt(1 + b)
    val count = when { m < 40 -> 24; m < 60 -> 14; m < 84 -> 7; else -> 3 }
    val tau = 4.0 * 2.0.pow(-(m - 40) / 24.0).coerceAtMost(1.5)
    for (k in 1..count) {
        val f = k * f0 * sqrt(1 + b * k * k); if (f > SR * 0.45) break
        val a = when { m < 40 -> if (k == 1) 0.08 else 1 / sqrt(k.toDouble()); m < 60 -> 1.0 / k; else -> 1.0 / (k * k) }
        // rotation oscillator with decay: cheap and exact
        val w = 2 * PI * f / SR; val d = exp(-(1 + 0.12 * k) / (tau * SR)); val cr = cos(w) * d; val ci = sin(w) * d
        var x = a * cos(k * 1.7); var y = a * sin(k * 1.7)
        for (i in at until n) { out[i] += y; val nx = x * cr - y * ci; y = x * ci + y * cr; x = nx }
    }
    var e = 0.0; val w = minOf(n - at, SR / 5); for (i in at until at + w) e += out[i] * out[i]
    val rms = sqrt(e / w); val rnd = java.util.Random(seed.toLong()); val nr = rms * 10.0.pow(-snrDb / 20)
    return FloatArray(n) { ((out[it] + nr * rnd.nextGaussian()) * 0.1 / rms).toFloat() }
}
fun <T> keys(r: IntRange, f: (Int) -> T): List<Pair<Int, T>> =
    IntStream.rangeClosed(r.first, r.last).parallel().mapToObj { it to f(it) }.toList()

class DetectStress { @Test fun run() {
    for (snr in listOf(40.0, 20.0, 10.0)) for (d in listOf(0, -30, -45, -80, -120)) {
        val res = keys(21..108) { m ->
            val s = strike(m, nominal(m) * c2r(d.toDouble()), good.b(m), snr, 0.8)
            val off = (0.4 * SR).toInt()
            val plain = KeyIdentifier(SR, 16384).identify(s, 440.0, off)?.midi
            val aware = KeyIdentifier(SR, 16384).identify(s, 440.0 * c2r(d.toDouble()), off)?.midi
            plain to aware }
        println("DETECT snr=$snr flat=$d  A4=440: ${res.count { it.second.first == it.first }}/88   told the piano's own pitch: ${res.count { it.second.second == it.first }}/88  missed=${res.filter { it.second.second != it.first }.map { it.first to it.second.second }}")
    } } }

class MeasureStress { @Test fun run() {
    for (snr in listOf(40.0, 20.0)) for (d in listOf(0, -30, -55, -80, -120)) {
        val res = keys(21..91) { m ->
            val f1 = nominal(m) * c2r(d.toDouble()); val b = poor.b(m); val s = strike(m, f1, b, snr, 2.8)
            fun err(guess: Double) = StringMeasure.measure(s, SR, m, guess, KeyIdentifier.nominalB(m))?.let { cents(it.f1Hz, f1) to (it.b / b - 1) }
            val fit = KeyIdentifier(SR, 16384).identify(s, 440.0 * c2r(d.toDouble()), (0.4 * SR).toInt())
            err(nominal(m)) to (fit?.let { err(it.f1) }) }
        fun say(l: List<Pair<Int, Pair<Double, Double>?>>): String { val ok = l.filter { it.second != null }
            val p = ok.map { abs(it.second!!.first) }.sorted(); val bb = ok.map { abs(it.second!!.second) }.sorted()
            return "read ${ok.size}/71, pitch err median ${"%.2f".format(p[p.size / 2])}c, >1c: ${ok.filter { abs(it.second!!.first) > 1 }.map { it.first }}, B err median ${"%.1f".format(100 * bb[bb.size / 2])}% >20%: ${ok.filter { abs(it.second!!.second) > .2 }.map { it.first }}" }
        println("MEASURE snr=$snr flat=$d guess=nominal    ${say(res.map { it.first to it.second.first })}")
        println("MEASURE snr=$snr flat=$d guess=identified ${say(res.map { it.first to it.second.second })}")
    } } }

class CurveStress { @Test fun run() {
    fun session(bs: Map<Int, Double>): TuningSession { val s = TuningSession(440.0, TunerSettings())
        for ((m, b) in bs) check(s.record(NoteMeasurement(m, nominal(m), b, 0.0, emptyList(), 0L))) ; s.finishSampling(); return s }
    for (p in listOf(good, poor)) {
        val truth = session((21..108).associateWith { p.b(it) })
        println("CURVE ${p.name}: true stretch " + listOf(21, 33, 45, 57, 69, 81, 93, 105, 108).joinToString { "${Notes.name(it)} ${"%.1f".format(cents(truth.targetF1(it), nominal(it)))}c" })
        val runs = (1..40).toList().parallelStream().map { seed -> val r = Random(seed)
            val s = session((TunerSettings.SAMPLE_SET + 69).associateWith { p.b(it) * (1 + 0.05 * (r.nextDouble() * 2 - 1)) })
            (21..108).map { m -> val k = PartialMap.listening(m); abs(cents(s.targetPartialHz(m, k), truth.targetPartialHz(m, k))) } }.toList()
        for ((n, rg) in listOf("bass A0-B2" to 21..47, "middle C3-B5" to 48..83, "treble C6-C8" to 84..108)) {
            val e = runs.flatMap { r -> rg.map { r[it - 21] } }.sorted()
            println("CURVE ${p.name}, 8 notes sampled, $n: target err median ${"%.2f".format(e[e.size / 2])}c  p95 ${"%.2f".format(e[e.size * 95 / 100])}c  max ${"%.2f".format(e.last())}c") }
    }
    val s = TuningSession(440.0, TunerSettings())
    for (d in listOf(-30, -55, -80)) println("CURVE sample of a string $d c off accepted: ${s.record(NoteMeasurement(60, nominal(60) * c2r(d.toDouble()), 4e-4, 0.0, emptyList(), 0L))}")
} }

class StrobeStress { @Test fun run() {
    for (snr in listOf(40.0, 20.0)) for (d in listOf(0.3, 2.0, 10.0, 25.0, 50.0, 100.0)) {
        val res = keys(21..108) { m -> val k = PartialMap.listening(m); val b = good.b(m); val f1 = nominal(m)
            val s = strike(m, f1 * c2r(-d), b, snr, 2.3)
            val t = k * f1 * sqrt((1 + b * k * k) / (1 + b)); val r = PhaseReader(SR, t); val v = ArrayList<Double>()
            var i = 0; while (i + 1024 <= s.size) { r.push(s.copyOfRange(i, i + 1024))?.let { if (it.shown) v += it.cents }; i += 1024 }
            v.sort(); if (v.size < 5) null else v[v.size / 2] + d }
        val e = res.mapNotNull { it.second }.map { abs(it) }.sorted()
        println("STROBE snr=$snr off by $d c: read ${e.size}/88, err median ${if (e.isEmpty()) "-" else "%.3f".format(e[e.size / 2])}c, >0.5c off: ${res.filter { it.second != null && abs(it.second!!) > .5 }.map { it.first }}, unread: ${res.filter { it.second == null }.map { it.first }}")
    }
    val s = strike(40, nominal(40), good.b(40), 40.0, 1.0); val id = KeyIdentifier(SR, 16384)
    repeat(30) { id.identify(s, 440.0) }; val t0 = System.nanoTime(); repeat(30) { id.identify(s, 440.0) }
    println("COST one identification on this PC: ${"%.1f".format((System.nanoTime() - t0) / 30e6)} ms")
} }
