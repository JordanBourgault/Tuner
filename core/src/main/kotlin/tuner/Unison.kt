package tuner

import at.clavierhaus.claviertuner.measure.PartialMap
import kotlinx.serialization.Serializable
import kotlin.math.*

/**
 * Where a string stands against the one it is matched to, both sounding.
 * [apart] in cents, never negative. [side]: +1 the string is sharp, -1 flat, 0 when that cannot be told.
 */
@Serializable
data class Unison(
    val apart: Double, val side: Int, val beatsPerSecond: Double,
    /** One more string sounds, well away from both: a wedge that leaks, or the wrong string being turned. */
    val another: Boolean = false,
) {
    /** As close as this can tell; slower beats show in [StringView.beating]. */
    val together get() = side == 0 && apart < TOGETHER_CENTS
    companion object { const val TOGETHER_CENTS = 1.1 }
}

/**
 * Tells which way to turn a string that beats against its neighbour. The beat alone cannot: 3 cents flat and 3 cents
 * sharp beat alike. But the first string of the key has just been read by itself, [reference] cents from the curve. So the
 * two pitches in the sound are found, the one nearer that reading is the first string, and the other one is this string.
 * [wide]: for a rough pass, over two semitones to either side, to a few cents only, on a lower partial.
 * Some strings beat by themselves: [ownBeat] is where the first string's second pitch lies, in cents from its main one.
 * When both are about as near, or the other way round explains the sound almost as well, no side is named.
 */
class UnisonReader(midi: Int, curve: Curve, reference: Double, private val ownBeat: Double? = null, private val wide: Boolean = false, private val sampleRate: Int = 48_000) {
    private val partial = if (!wide) PartialMap.listening(midi) else if (midi < 48) 3 else if (midi < 72) 2 else 1
    private val at = curve.partialHz(midi, partial) * 2.0.pow(reference / 1200)
    private val centHz = at * ln(2.0) / 1200
    /** Cents are not even in Hz: over two semitones the difference is a tenth. */
    private fun centsAt(hz: Double) = 1200 * log2(1 + hz / at)
    /** How exactly the first string was read. */
    private val slack = if (wide) 3.0 else if (midi >= 84) 2.0 else 1.0
    private val slip = if (wide) 10.0 else SLIP_CENTS
    /** The shortest strings: 50 cents is over 100 Hz up there, so look twice as often. */
    private val quick = if (midi >= 90) 2 else 1
    /** Wide: as far as the string's next partial stays out of it. */
    private val reach = if (wide) minOf(WIDE_CENTS * centHz, 0.42 * curve.f1(midi)) else minOf(REACH_CENTS * centHz, REACH_HZ * quick)
    private val stride = if (wide) (sampleRate / (2.6 * reach)).toInt().coerceIn(32, STEP) else STEP / quick
    /** Counted in strides: the longest stretch looked at, the last part of it, and the least that will do. */
    private val longest: Int
    private val shortWindow: Int
    private val shortest: Int
    init {
        val rate = sampleRate / stride.toDouble()
        if (wide) {
            // no longer than the steps of the search can follow: about 3 cents are told apart then
            longest = (rate * (GRID / (4 * reach)).coerceIn(0.25, 1.2)).toInt(); shortWindow = longest; shortest = minOf(longest, (rate * 0.25).toInt())
        } else { longest = LONGEST * quick; shortWindow = SHORT_WINDOW * quick; shortest = SHORTEST * quick }
    }

    /** Lets the partial through and keeps its neighbours, one fundamental away, out. */
    private val window = (3 * sampleRate / (0.9 * curve.f1(midi))).toInt().coerceIn(if (wide) 384 else 768 / quick, 4096).let { n -> DoubleArray(n) { val p = 2 * PI * (it + 0.5) / n; 0.42 - 0.5 * cos(p) + 0.08 * cos(2 * p) } }
    private val raw = FloatArray(window.size)
    private var rawAt = 0
    private var count = 0L
    internal val re = ArrayList<Double>(); private val im = ArrayList<Double>()

    /** A new strike, [samplesAgo]: what rang before says nothing about it. */
    fun struck(samplesAgo: Int = 0) {
        val since = samplesAgo - window.size - (SETTLE_S * sampleRate).toInt()
        wait = maxOf(0, -since)
        val keep = minOf(re.size, maxOf(0, since / stride))
        re.subList(0, re.size - keep).clear(); im.subList(0, im.size - keep).clear()
    }
    private var wait = 0

    fun push(samples: FloatArray) {
        for (s in samples) {
            raw[rawAt] = s; rawAt = (rawAt + 1) % raw.size; count++
            if (wait > 0) { wait--; continue }
            if (count % stride != 0L) continue
            var a = 0.0; var b = 0.0; val w = 2 * PI * at / sampleRate; val first = count - raw.size
            var c = cos(w * first); var d = sin(w * first); val cw = cos(w); val sw = sin(w)
            for (n in raw.indices) { val v = raw[(rawAt + n) % raw.size] * window[n]; a += v * c; b -= v * d; val x = c * cw - d * sw; d = d * cw + c * sw; c = x }
            re += a; im += b
            if (re.size > longest) { re.removeAt(0); im.removeAt(0) }
        }
    }

    /** The longest stretch that makes sense: while the lever is turning only the last moment does. */
    fun read(): Unison? {
        for (n in listOf(re.size, shortWindow).distinct()) if (n in shortest..re.size) {
            val two = explain(re.size - n, n); val all = pitches(re.size - n, n) ?: return two
            val told = sorted(all) ?: two ?: continue
            // which string the lever is on cannot be known then, so no side; and the first moments of a strike prove nothing
            return if (!told.another) told else if (n >= shortWindow) told.copy(side = 0) else null
        }
        return null
    }

    /** One pitch in the sound, in cents from the reference, and its strength. */
    data class Pitch(val cents: Double, val db: Double)

    /** Tells the strings apart when more than two pitches sound; null when that does not help. */
    private fun sorted(all: List<Pitch>): Unison? {
        val first = all.filter { abs(it.cents) <= slip }.maxByOrNull { it.db - 2 * abs(it.cents) } ?: return null
        val own = ownBeat?.let { o -> all.filter { it !== first && abs(it.cents - first.cents - o) < OWN_BEAT_WITHIN }.maxByOrNull { it.db } }
        val rest = all.filter { it !== first && it !== own }.sortedByDescending { it.db }
        // close to a string that beats by itself, what is left of its own sound is easily taken for the other string
        val other = (if (ownBeat != null) rest.firstOrNull { abs(it.cents - first.cents) > abs(ownBeat) + OWN_BEAT_WITHIN } else null) ?: rest.firstOrNull() ?: return if (own != null) Unison(0.0, 0, 0.0) else null
        // a string's own two pitches lie close together; what is well away from both strings is a third one
        val another = rest.any { abs(it.cents - other.cents) > THIRD_CENTS && abs(it.cents - first.cents) > THIRD_CENTS && it.db > other.db - THIRD_DB } && abs(other.cents - first.cents) > THIRD_CENTS
        if (own == null && !another) return null // two pitches at most, or too tangled: the closer look at two decides
        val off = other.cents - first.cents
        return Unison(abs(off), if (abs(off) > 1.2) sign(off).toInt() else 0, abs(off) * centHz, another)
    }

    /** A string sounding alone: its main pitch, and where its second one lies from there, null when it has none. */
    data class Solo(val main: Double, val second: Double?)
    fun solo(): Solo? {
        if (re.size < OWN_BEAT_RING * quick) return null
        val all = pitches(0, re.size, SOLO_QUIETEST_DB, SOLO_NEXT) ?: return null; val main = all.maxBy { it.db }
        return all.filter { abs(it.cents - main.cents) in 1.5..4.0 }.maxByOrNull { it.db }.let { Solo(main.cents, it?.run { cents - main.cents }) }
    }

    /** Every pitch in the sound, up to [MOST_PITCHES], found one after the other and each moved to where it fits best beside the rest. */
    internal fun pitches(from: Int, n: Int, quietest: Double = QUIETEST_DB, next: Double = NEXT_PITCH): List<Pitch>? {
        val rate = sampleRate / stride.toDouble(); val seconds = n / rate
        val x = DoubleArray(n) { re[from + it] }; val y = DoubleArray(n) { im[from + it] }
        val energy = (0 until n).sumOf { x[it] * x[it] + y[it] * y[it] }
        val early = (0 until n / 2).sumOf { x[it] * x[it] + y[it] * y[it] }
        val decay = (ln(early / (energy - early + 1e-30)) / seconds).coerceIn(0.1, 12.0)
        val step = minOf(0.25 * centHz, 1 / (8 * seconds)).coerceAtLeast(reach / GRID); val half = ceil(reach / step).toInt()
        val fade = DoubleArray(n) { exp(-decay * it / rate) }
        val cr = DoubleArray(2 * half + 1); val ci = DoubleArray(2 * half + 1); val gr = DoubleArray(2 * half + 1); val gi = DoubleArray(2 * half + 1)
        for (j in cr.indices) turn((j - half) * step / rate, n) { t, c, s -> val u = x[t] * fade[t]; val v = y[t] * fade[t]; cr[j] += u * c + v * s; ci[j] += v * c - u * s }
        for (j in gr.indices) turn(j * step / rate, n) { t, c, s -> val f = fade[t] * fade[t]; gr[j] += f * c; gi[j] += f * s }
        val g0 = gr[0]; val near = maxOf(1.0, OWN_LINE / (seconds * step)).toInt()
        val at = ArrayList<Int>(); val ar = ArrayList<Double>(); val ai = ArrayList<Double>()
        /** What is left of the sound at grid point [j] once every pitch but [but] is taken out, as (re, im). */
        fun left(j: Int, but: Int): Double {
            var a = cr[j]; var b = ci[j]
            for (l in at.indices) if (l != but) { val d = at[l] - j; val hr = gr[abs(d)]; val hi = if (d >= 0) gi[d] else -gi[-d]; a -= ar[l] * hr - ai[l] * hi; b -= ar[l] * hi + ai[l] * hr }
            leftRe = a; leftIm = b; return a * a + b * b
        }
        fun place(l: Int): Double {
            var most = 0.0; var where = -1
            for (j in cr.indices) if (at.indices.none { it != l && abs(at[it] - j) < near }) { val e = left(j, l); if (e > most) { most = e; where = j } }
            if (where < 0) return 0.0
            left(where, l); at[l] = where; ar[l] = leftRe / g0; ai[l] = leftIm / g0
            return most / g0
        }
        while (at.size < MOST_PITCHES) {
            at += 0; ar += 0.0; ai += 0.0
            val gain = place(at.lastIndex)
            if (gain < next * energy) { at.removeAt(at.lastIndex); ar.removeAt(ar.lastIndex); ai.removeAt(ai.lastIndex); break }
            repeat(4) { for (l in at.indices) place(l) }
        }
        if (at.isEmpty()) return null
        val db = at.indices.map { 10 * log10(ar[it] * ar[it] + ai[it] * ai[it] + 1e-30) }; val top = db.max()
        return at.indices.filter { db[it] > top - quietest }.map { Pitch(centsAt((at[it] - half) * step), db[it] - top) }
    }
    private var leftRe = 0.0; private var leftIm = 0.0

    private fun explain(from: Int, n: Int): Unison? {
        val rate = sampleRate / stride.toDouble(); val seconds = n / rate
        val x = DoubleArray(n) { re[from + it] }; val y = DoubleArray(n) { im[from + it] }
        val energy = (0 until n).sumOf { x[it] * x[it] + y[it] * y[it] }
        val early = (0 until n / 2).sumOf { x[it] * x[it] + y[it] * y[it] }
        val decay = (ln(early / (energy - early + 1e-30)) / seconds).coerceIn(0.1, 12.0)
        val step = minOf(0.25 * centHz, 1 / (8 * seconds)).coerceAtLeast(reach / GRID)
        val half = ceil(reach / step).toInt(); val free = maxOf(1, (slip * centHz / step).roundToInt()); val margin = maxOf(1, (slack * MARGIN * centHz / step).roundToInt()); val gap = maxOf(1, (0.5 * centHz / step).roundToInt())

        var alone = 0.0; var aloneAt = 0
        // by what the pair would mean: this string flat, cannot tell, sharp
        val best = DoubleArray(3); val firstAt = IntArray(3); val otherAt = IntArray(3)
        for (d in listOf(0.4 * decay, decay, 1.8 * decay)) {
            val fade = DoubleArray(n) { exp(-d * it / rate) }
            /** How much of each pitch is in the sound, and how alike two pitches look over this stretch. */
            val cr = DoubleArray(2 * half + 1); val ci = DoubleArray(2 * half + 1)
            for (j in cr.indices) turn((j - half) * step / rate, n) { t, c, s -> val u = x[t] * fade[t]; val v = y[t] * fade[t]; cr[j] += u * c + v * s; ci[j] += v * c - u * s }
            val span = half + free
            val gr = DoubleArray(span + 1); val gi = DoubleArray(span + 1)
            for (j in gr.indices) turn(j * step / rate, n) { t, c, s -> val f = fade[t] * fade[t]; gr[j] += f * c; gi[j] += f * s }
            val g0 = gr[0]
            for (j in cr.indices) { val e = (cr[j] * cr[j] + ci[j] * ci[j]) / g0; if (e > alone) { alone = e; aloneAt = j - half } }
            for (a in -free..free) for (j in cr.indices) {
                val b = j - half; val apart = b - a; if (abs(apart) < gap || abs(b) < abs(a)) continue
                val i = a + half; val hr = gr[abs(apart)]; val hi = if (apart > 0) gi[apart] else -gi[-apart]
                val det = g0 * g0 - hr * hr - hi * hi; if (det < 1e-6 * g0 * g0) continue
                // two pitches together: least squares on both at once
                val pa = cr[i] * cr[i] + ci[i] * ci[i]; val pb = cr[j] * cr[j] + ci[j] * ci[j]
                val qr = cr[i] * cr[j] + ci[i] * ci[j]; val qi = cr[i] * ci[j] - ci[i] * cr[j]
                val e = (g0 * (pa + pb) - 2 * (qr * hr - qi * hi)) / det
                val k = if (abs(b) - abs(a) < margin) 1 else if (b > 0) 2 else 0
                // between two that explain it alike, the one where the first string stayed where it was read
                val worth = e - energy * STAYS * (a * step / centHz).pow(2)
                if (worth > best[k]) { best[k] = worth; firstAt[k] = a; otherAt[k] = b }
            }
        }
        fun left(e: Double) = (1 - e / energy).coerceAtLeast(0.0) + FLOOR
        val k = (0..2).maxBy { best[it] }
        val two = left(best[k]); val one = left(alone)
        if (minOf(two, one) > UNEXPLAINED) return null
        val cents = { steps: Int -> centsAt(steps * step) }
        // one pitch does as well, and leaves next to nothing over: they are together, or only one of them sounds
        if (one < two * CLEARLY && one < ONE_PITCH) {
            if (n < re.size) return null // the quieter string may have died away by now: only the whole ring can say so
            val off = cents(aloneAt)
            return Unison(abs(off), if (abs(off) > slack + 0.3) sign(off).toInt() else 0, abs(aloneAt * step))
        }
        val apart = abs(otherAt[k] - firstAt[k])
        val known = k != 1 && one >= two * CLEARLY && left(best[2 - k]) > two * CLEARLY
        // something else is sounding too, and no side stands out: no answer is better than a wrong "together"
        if (!known && two > ONE_PITCH) return null
        return Unison(abs(cents(otherAt[k]) - cents(firstAt[k])), if (known) k - 1 else 0, apart * step)
    }

    private inline fun turn(cyclesPerSample: Double, n: Int, each: (Int, Double, Double) -> Unit) {
        val w = 2 * PI * cyclesPerSample; val cw = cos(w); val sw = sin(w); var c = 1.0; var s = 0.0
        for (t in 0 until n) { each(t, c, s); val x = c * cw - s * sw; s = s * cw + c * sw; c = x }
    }

    private companion object {
        const val STEP = 256
        const val SETTLE_S = 0.06
        const val REACH_CENTS = 50.0
        const val WIDE_CENTS = 230.0
        /** How far the first string may have slipped since it was read. */
        const val SLIP_CENTS = 4.0
        const val MARGIN = 0.6
        const val REACH_HZ = 70.0
        /** 2.6, 0.7 and 0.4 seconds. */
        const val LONGEST = 490
        const val SHORT_WINDOW = 130
        const val SHORTEST = 75
        const val FLOOR = 0.004
        const val UNEXPLAINED = 0.35
        const val ONE_PITCH = 0.05
        const val STAYS = 0.004
        /** Steps from the middle to either end of the search: a sixth of a cent each. */
        const val GRID = 300
        const val MOST_PITCHES = 5
        const val NEXT_PITCH = 0.03
        const val QUIETEST_DB = 11.0
        /** Pitches closer than this share of what the ring can tell apart are one. */
        const val OWN_LINE = 0.8
        const val OWN_BEAT_WITHIN = 1.2
        const val SOLO_QUIETEST_DB = 16.0
        const val SOLO_NEXT = 0.015
        const val THIRD_CENTS = 4.0
        const val THIRD_DB = 8.0
        /** One second. */
        const val OWN_BEAT_RING = 190
        const val CLEARLY = 1.6
    }
}
