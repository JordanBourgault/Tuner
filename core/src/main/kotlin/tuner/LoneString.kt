package tuner

import at.clavierhaus.claviertuner.measure.PartialMap
import kotlin.math.*

/**
 * Reads one string that sounds alone. A single string is steadier than any one of its overtones: each of them can fade
 * to almost nothing and come back while the string rings on, and its pitch wobbles by a cent or two as it does. So several
 * are followed, each weighing as much as it is loud. They do not agree to the cent, since no string is as stiff as the
 * curve has it, so where each stands from the one the app listens to ([PartialMap]) is learned and taken off.
 */
internal class LoneString(private val midi: Int, private val curve: Curve, private val sampleRate: Int) {
    private val main = PartialMap.listening(midi)
    private val partials = (max(1, main - if (main > 4) 3 else 2)..main + if (main > 4) 2 else 3).filter { curve.partialHz(midi, it) < 10_000 }
    private val home = partials.map { curve.partialHz(midi, it) }
    /** Keeps the neighbouring overtones, one fundamental away, out. */
    private val window = (3 * sampleRate / (0.9 * curve.f1(midi))).toInt().coerceIn(1536, 6144).let { n -> DoubleArray(n) { val p = 2 * PI * (it + 0.5) / n; 0.42 - 0.5 * cos(p) + 0.08 * cos(2 * p) } }
    private val memory = (MEMORY_S * sampleRate).toInt()

    /** Where to look, in cents from the curve; null until something is known. It outlives the strike: the string is still about there. */
    var centre: Double? = null
        private set
    private val apart = DoubleArray(partials.size); private val learned = DoubleArray(partials.size); private val looks = IntArray(partials.size)
    private val floor = DoubleArray(partials.size) { Double.NaN }
    private val loud = ArrayDeque<Double>()
    private var before = 0.0
    /** The damper is on the string: what is left is no longer its pitch. */
    var damped = false
        private set

    fun struck() { damped = false; loud.clear() }

    /** A first idea of where the string is, or a better one when it cannot be read where it was. */
    fun lookAt(cents: Double, reading: Boolean) { val c = centre; if (c == null || !reading && abs(cents - c) > 12 || abs(cents - c) > 45) { centre = cents; damped = false; loud.clear() } }

    /** Cents from the curve now, from the end of [recent]; null when it cannot be told. [since]: samples since the last bang. */
    fun read(recent: FloatArray, since: Int): Double? {
        val c0 = centre ?: 0.0
        val span = minOf(memory, since - (SETTLE_S * sampleRate).toInt() - window.size)
        val length = window.size + max(0, span); val from = recent.size - length
        val cents = DoubleArray(partials.size) { Double.NaN }; val weight = DoubleArray(partials.size); val clear = DoubleArray(partials.size); var now = 0.0
        for (i in partials.indices) {
            val hz = home[i] * 2.0.pow(c0 / 1200); val reach = hz * (2.0.pow(REACH_CENTS / 1200) - 1)
            val stride = (sampleRate / (2.2 * reach)).toInt().coerceIn(64, 1024); val w = 2 * PI * hz / sampleRate
            val re = DoubleArray(length); val im = DoubleArray(length); val cw = cos(w); val sw = sin(w); var c = 1.0; var s = 0.0
            for (n in 0 until length) { val v = recent[from + n]; re[n] = v * c; im[n] = -v * s; val x = c * cw - s * sw; s = s * cw + c * sw; c = x }
            var rr = 0.0; var ri = 0.0; var power = 0.0; var a0 = 0.0; var b0 = 0.0; var count = 0
            // from the end backwards, so that the last look always lies on the newest sound
            var at = length - window.size
            while (at >= 0) {
                var a = 0.0; var b = 0.0; for (n in window.indices) { a += re[at + n] * window[n]; b += im[at + n] * window[n] }
                if (count > 0) { rr += a0 * a + b0 * b; ri += b0 * a - a0 * b } else { now += (a * a + b * b) * partials[i] * partials[i]; val db = 10 * log10(a * a + b * b + 1e-20); floor[i] = if (floor[i].isNaN()) db else minOf(floor[i] + CREEP_DB, db) }
                power += a * a + b * b; a0 = a; b0 = b; count++; at -= stride
            }
            clear[i] = 10 * log10(power / count + 1e-20) - floor[i]
            if (count < 3 || clear[i] < CLEAR_DB) continue
            val off = 1200 * log2(1 + atan2(ri, rr) * sampleRate / (2 * PI * stride) / hz); if (abs(off) > REACH_CENTS) continue
            cents[i] = c0 + off
            weight[i] = power / count * partials[i] * partials[i]
        }
        val db = 10 * log10(now + 1e-20)
        // a string alone dies away evenly; a sudden fall of all its overtones together is the damper
        if (!damped && midi < UNDAMPED && loud.size == LOOKBACK && loud.take(LOOKBACK / 2).min() - db > DAMPED_DB) { damped = true; before = loud.first() }
        else if (damped && db > before - DAMPED_DB / 2) damped = false
        loud.addLast(db); if (loud.size > LOOKBACK) loud.removeFirst()
        if (centre == null || damped) return null

        val own = partials.indexOf(main)
        if (!cents[own].isNaN() && clear[own] > VERY_CLEAR_DB) for (i in partials.indices) if (i != own && clear[i] > VERY_CLEAR_DB && !cents[i].isNaN()) { val w = minOf(weight[i], weight[own]); learned[i] += w; apart[i] += w * (cents[i] - cents[own]); looks[i]++ }
        var sum = 0.0; var all = 0.0; var squares = 0.0; var voices = 0; var strong = false
        for (i in partials.indices) {
            if (cents[i].isNaN() || i != own && looks[i] < LEARNED) continue
            val off = if (i == own) 0.0 else apart[i] / learned[i]; if (abs(off) > ODD_CENTS) continue
            val v = cents[i] - off - c0
            sum += weight[i] * v; squares += weight[i] * v * v; all += weight[i]; voices++; if (clear[i] > VERY_CLEAR_DB) strong = true
        }
        // the overtones of a string say the same; a click, or what is left under the damper, says something else in each
        if (all == 0.0 || !strong || voices > 1 && sqrt(max(0.0, squares / all - (sum / all).pow(2))) > AGREE_CENTS) return null
        return (c0 + sum / all).also { if (abs(it - c0) > RECENTRE_CENTS) centre = it }
    }

    companion object {
        private const val MEMORY_S = 0.15
        /** The knock of the hammer. */
        private const val SETTLE_S = 0.03
        private const val REACH_CENTS = 60.0
        private const val RECENTRE_CENTS = 10.0
        private const val CLEAR_DB = 10.0
        private const val VERY_CLEAR_DB = 14.0
        private const val AGREE_CENTS = 2.5
        private const val CREEP_DB = 0.004
        private const val LEARNED = 5
        private const val ODD_CENTS = 25.0
        /** Pieces of sound looked back for the damper: 0.2 seconds. */
        const val LOOKBACK = 10
        private const val DAMPED_DB = 12.0
        /** The top strings have no dampers, and die away almost as fast by themselves. */
        private const val UNDAMPED = 88
    }
}
