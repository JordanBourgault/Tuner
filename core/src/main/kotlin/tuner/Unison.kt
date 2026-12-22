package tuner

import at.clavierhaus.claviertuner.measure.PartialMap
import kotlin.math.*

/**
 * Where a string stands against the one it is matched to, both sounding.
 * [apart] in cents, never negative. [side]: +1 the string is sharp, -1 flat, 0 when that cannot be told.
 */
data class Unison(val apart: Double, val side: Int, val beatsPerSecond: Double) {
    /** As close as this can tell; slower beats show in [StringView.beating]. */
    val together get() = side == 0 && apart < TOGETHER_CENTS
    companion object { const val TOGETHER_CENTS = 1.1 }
}

/**
 * Tells which way to turn a string that beats against its neighbour. The beat alone cannot: 3 cents flat and 3 cents
 * sharp beat alike. But the first string of the key has just been read by itself, [reference] cents from the curve. So the
 * two pitches in the sound are found, the one nearer that reading is the first string, and the other one is this string.
 * When both are about as near, or the other way round explains the sound almost as well, no side is named.
 */
class UnisonReader(midi: Int, curve: Curve, reference: Double, private val sampleRate: Int = 48_000) {
    private val partial = PartialMap.listening(midi)
    private val at = curve.partialHz(midi, partial) * 2.0.pow(reference / 1200)
    private val centHz = at * ln(2.0) / 1200
    /** How exactly the first string was read. */
    private val slack = if (midi >= 84) 2.0 else 1.0
    /** The shortest strings: 50 cents is over 100 Hz up there, so look twice as often. */
    private val quick = if (midi >= 90) 2 else 1
    private val stride = STEP / quick
    private val reach = minOf(REACH_CENTS * centHz, REACH_HZ * quick)

    /** Lets the partial through and keeps its neighbours, one fundamental away, out. */
    private val window = (3 * sampleRate / (0.9 * curve.f1(midi))).toInt().coerceIn(768 / quick, 4096).let { n -> DoubleArray(n) { val p = 2 * PI * (it + 0.5) / n; 0.42 - 0.5 * cos(p) + 0.08 * cos(2 * p) } }
    private val raw = FloatArray(window.size)
    private var rawAt = 0
    private var count = 0L
    private val re = ArrayList<Double>(); private val im = ArrayList<Double>()

    /** A new strike: what rang before says nothing about it. */
    fun struck() { re.clear(); im.clear(); wait = window.size + (SETTLE_S * sampleRate).toInt() }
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
            if (re.size > LONGEST * quick) { re.removeAt(0); im.removeAt(0) }
        }
    }

    /** The longest stretch that makes sense: while the lever is turning only the last moment does. */
    fun read(): Unison? {
        for (n in listOf(re.size, SHORT_WINDOW * quick)) if (n in SHORTEST * quick..re.size) explain(re.size - n, n)?.let { return it }
        return null
    }

    private fun explain(from: Int, n: Int): Unison? {
        val rate = sampleRate / stride.toDouble(); val seconds = n / rate
        val x = DoubleArray(n) { re[from + it] }; val y = DoubleArray(n) { im[from + it] }
        val energy = (0 until n).sumOf { x[it] * x[it] + y[it] * y[it] }
        val early = (0 until n / 2).sumOf { x[it] * x[it] + y[it] * y[it] }
        val decay = (ln(early / (energy - early + 1e-30)) / seconds).coerceIn(0.1, 12.0)
        val step = minOf(0.25 * centHz, 1 / (8 * seconds)).coerceAtLeast(reach / 600)
        val half = ceil(reach / step).toInt(); val free = maxOf(1, (SLIP_CENTS * centHz / step).roundToInt()); val margin = maxOf(1, (slack * MARGIN * centHz / step).roundToInt()); val gap = maxOf(1, (0.5 * centHz / step).roundToInt())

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
        val cents = { steps: Int -> steps * step / centHz }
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
        return Unison(cents(apart), if (known) k - 1 else 0, apart * step)
    }

    private inline fun turn(cyclesPerSample: Double, n: Int, each: (Int, Double, Double) -> Unit) {
        val w = 2 * PI * cyclesPerSample; val cw = cos(w); val sw = sin(w); var c = 1.0; var s = 0.0
        for (t in 0 until n) { each(t, c, s); val x = c * cw - s * sw; s = s * cw + c * sw; c = x }
    }

    private companion object {
        const val STEP = 256
        const val SETTLE_S = 0.06
        const val REACH_CENTS = 50.0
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
        const val CLEARLY = 1.6
    }
}
