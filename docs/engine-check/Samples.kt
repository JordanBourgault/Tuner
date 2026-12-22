package stress
import at.clavierhaus.claviertuner.settings.TunerSettings
import at.clavierhaus.claviertuner.tuning.*
import at.clavierhaus.claviertuner.measure.PartialMap
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
class SampleCount { @Test fun run() {
    fun session(bs: Map<Int, Double>): TuningSession { val s = TuningSession(440.0, TunerSettings())
        for ((m, b) in bs) check(s.record(NoteMeasurement(m, nominal(m), b, 0.0, emptyList(), 0L))); s.finishSampling(); return s }
    val base = TunerSettings.SAMPLE_SET + 69
    val sets = mapOf("8 standard" to base, "+2 at the break" to base + listOf(43, 44), "+3 treble" to base + listOf(79, 88, 90),
        "+2 break +3 treble" to base + listOf(43, 44, 79, 88, 90), "every 3rd key to G6" to (21..91 step 3).toList() + base)
    // many differently uneven pianos, not one, so a lucky key does not decide
    val pianos = (1..30).map { seed -> Random(seed).let { r -> val sc = DoubleArray(128) { kotlin.math.exp(0.12 * (r.nextDouble() * 2 - 1)) }; { m: Int -> poor.b(m) / 1.0 * sc[m] } } }
    for ((n, set) in sets) { val e = pianos.parallelStream().map { b -> val truth = session((21..108).associateWith(b)); val s = session(set.distinct().associateWith(b))
            (21..108).map { m -> val k = PartialMap.listening(m); abs(cents(s.targetPartialHz(m, k), truth.targetPartialHz(m, k))) } }.toList()
        fun q(r: IntRange) = e.flatMap { l -> r.map { l[it - 21] } }.sorted().let { "median ${"%.2f".format(it[it.size / 2])} p95 ${"%.2f".format(it[it.size * 95 / 100])}" }
        println("SAMPLES $n (${set.distinct().size} incl. A4): bass ${q(21..47)} | middle ${q(48..83)} | treble ${q(84..108)}") }
} }
