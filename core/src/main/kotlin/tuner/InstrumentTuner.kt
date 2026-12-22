package tuner

import at.clavierhaus.claviertuner.dsp.Fft
import kotlin.math.*

/** [strings] in the order they lie on the instrument, as MIDI notes. */
enum class Instrument(val label: String, val strings: List<Int>) {
    GUITAR("Guitar", listOf(40, 45, 50, 55, 59, 64)),
    VIOLIN("Violin", listOf(55, 62, 69, 76)),
    /** The usual tuning, with its high G. */
    UKULELE("Ukulele", listOf(67, 60, 64, 69)),
}

/**
 * A plain tuner for an instrument with a few strings, plucked or bowed. It finds the time after which the sound repeats
 * itself (the normalised square difference of McLeod and Wyvill), which works as well when the fundamental is too low for
 * a phone to hear. That tells which string it is. A bow keeps all overtones in line, so it reads a bowed string too; the
 * overtones of a plucked one, of nylon above all, are up to 15 cents out of line and die at their own pace. There the pitch
 * is that of the fundamental, or of the lowest overtone that is loud enough. Against equal temperament. Not thread-safe.
 */
class InstrumentTuner(val instrument: Instrument, private val sampleRate: Int = 48_000) {
    var a4Hz = 440.0
        set(v) { if (v != field) { field = v; forget() } }
    /** Listen for this string only (its MIDI note), however far off it is; null: whichever is nearest. */
    var only: Int? = null
        set(v) { if (v != field) { field = v; forget(); state = Tuning(midi = v, locked = v != null) } }
    /** Played with a bow, not plucked. */
    var bowed = false
        set(v) { if (v != field) { field = v; forget() } }
    var state = Tuning()
        private set

    private val hop = FloatArray(HOP); private var filled = 0
    private val all = FloatArray(LONG + HOP); private val recent = FloatArray(WINDOW)
    private val re = DoubleArray(SIZE); private val im = DoubleArray(SIZE); private val same = DoubleArray(LAGS)
    /** Two of them, to take the rumble of the room and the handling off. */
    private val held = DoubleArray(4)
    private var floorDb = Double.NaN
    private val heard = ArrayList<Double>()
    private var strays = 0
    private var silent = 0
    /** Plucked: the fundamental as last found, or 0, and the overtone it is read from. */
    private var track = 0.0; private var partial = 0
    private var sincePluck = 0
    private val levels = ArrayDeque<Double>()
    /** How loud the string itself was, in dB, look by look; and whether a hand has stopped it since the pluck. */
    private val rings = ArrayDeque<Double>()
    private var stopped = false
    private val hann = DoubleArray(LONG) { 0.5 - 0.5 * cos(2 * PI * it / LONG) }

    private fun hz(midi: Int) = a4Hz * 2.0.pow((midi - 69) / 12.0)
    private fun forget() { heard.clear(); strays = 0; track = 0.0; partial = 0; stopped = false; rings.clear(); state = state.copy(cents = null, fine = false, steady = false, sounding = false) }

    fun push(samples: FloatArray): Tuning {
        for (s in samples) { hop[filled++] = clean(s); if (filled == HOP) { filled = 0; step() } }
        return state
    }

    private fun clean(s: Float): Float {
        val a = 1 - 2 * PI * RUMBLE_HZ / sampleRate; var v = s.toDouble()
        for (n in 0..2 step 2) { val out = a * (held[n + 1] + v - held[n]); held[n] = v; held[n + 1] = out; v = out }
        return v.toFloat()
    }

    private fun step() {
        all.copyInto(all, 0, HOP); hop.copyInto(all, LONG); all.copyInto(recent, 0, LONG + HOP - WINDOW)
        val db = 10 * log10(hop.sumOf { it.toDouble() * it } / HOP + 1e-14)
        floorDb = if (floorDb.isNaN()) db else minOf(floorDb + CREEP_DB, db)
        val f = if (db - floorDb >= SOUND_DB) pitch() else null
        if (!bowed) return plucked(f, db)
        if (f == null) { if (++silent > PATIENCE) { heard.clear(); state = state.copy(sounding = false, steady = false) }; return }
        // one odd look is let pass; two are another string, or a peg that was turned
        if (heard.isNotEmpty() && abs(1200 * log2(f / median(heard.takeLast(SMOOTH)))) > JUMP_CENTS) { if (++strays < 2) return; heard.clear() }
        strays = 0; silent = 0
        heard += f; if (heard.size > STEADY) heard.removeAt(0)
        if (heard.size < ENOUGH) return
        val now = median(heard.takeLast(SMOOTH_BOW)); val midi = only ?: instrument.strings.minBy { abs(log2(now / hz(it))) }
        val sorted = heard.sorted()
        val steady = heard.size == STEADY && 1200 * log2(sorted[STEADY - 3] / sorted[2]) < STEADY_CENTS
        state = Tuning(midi, 1200 * log2(now / hz(midi)), true, steady, true, only != null)
    }

    private fun nearest(f: Double) = only ?: instrument.strings.minBy { abs(log2(f / hz(it))) }

    /** [f]: the rough pitch of the whole sound, or null. */
    private fun plucked(f: Double?, db: Double) {
        // the pluck itself is sharp, and the pick or finger is heard as much as the string
        if (levels.size == 3 && db - levels.min() > PLUCK_DB && db - floorDb >= SOUND_DB) { if (sincePluck > 2) { heard.clear(); partial = 0 }; sincePluck = 0; stopped = false; rings.clear() } else sincePluck++
        levels += db; if (levels.size > 3) levels.removeFirst()
        if (f != null) {
            if (track > 0 && abs(1200 * log2(f / track)) <= JUMP_CENTS) strays = 0
            else if (track == 0.0 || ++strays >= STRAYS) { track = f; strays = 0; partial = 0; heard.clear(); stopped = false; rings.clear() }
        }
        val now = if (track > 0) fundamental() else null
        // stopped by a hand it falls silent far quicker than by itself; the hollow body rings on, at a pitch of its own
        if (now != null && sincePluck >= SETTLE) { rings += ring; if (rings.size > STOP_LOOKS) rings.removeFirst(); if (heard.size >= ENOUGH + LATE && rings.max() - ring > STOP_DB) stopped = true }
        if (stopped) { state = state.copy(sounding = false, steady = false); return }
        if (now == null) { if (++silent > PATIENCE) { heard.clear(); track = 0.0; partial = 0; state = state.copy(sounding = false, steady = false) }; return }
        silent = 0; track = now
        val midi = nearest(now)
        if (sincePluck >= SETTLE) { heard += now; if (heard.size > SMOOTH_PLUCK + LATE) heard.removeAt(0) }
        // until it has settled the last reading of the same string stays
        if (heard.size < ENOUGH + LATE) { state = if (midi == state.midi) state.copy(sounding = true, steady = false) else Tuning(midi, sounding = true, locked = only != null); return }
        // a little late: a finger on its way to the next pluck must not show
        val sorted = heard.dropLast(LATE).sorted(); val mid = sorted[sorted.size / 2]
        state = Tuning(midi, 1200 * log2(mid / hz(midi)), true, sorted.size == SMOOTH_PLUCK && 1200 * log2(sorted[SMOOTH_PLUCK - 3] / sorted[2]) < STEADY_CENTS, true, only != null)
    }

    /** [track], measured on the lowest overtone that is loud enough; null once that is lost in the noise. */
    private var ring = 0.0
    private fun fundamental(): Double? {
        if (partial == 0) {
            val loud = (1..PARTIALS).map { if (it * track < sampleRate / 2.5) loudness(it * track) else 0.0 }
            partial = loud.indexOfFirst { it >= WEAK * loud.max() } + 1
        }
        val at = partial * track
        val wave = wave(at, HOP); val before = wave(at, 0); val size = hypot(wave[0], wave[1]); ring = 20 * log10(size + 1e-12); val aside = 3.0 * sampleRate / LONG
        if (size < CLEARLY * (loudness(at - aside) + loudness(at + aside)) / 2) return null
        // how far the wave turned against [at] while one hop went by
        val turn = atan2(wave[1] * before[0] - wave[0] * before[1], wave[0] * before[0] + wave[1] * before[1])
        return ((at + turn * sampleRate / (2 * PI * HOP)) / partial).takeIf { abs(1200 * log2(it / track)) < JUMP_CENTS }
    }
    private fun loudness(hz: Double): Double { val w = wave(hz, HOP); return hypot(w[0], w[1]) }
    /** What there is at [hz] in the [LONG] samples after [from]; its phase counted from the start of [all]. */
    private fun wave(hz: Double, from: Int): DoubleArray {
        val step = 2 * PI * hz / sampleRate; val c = cos(step); val s = -sin(step); var x = cos(step * from); var y = -sin(step * from); var a = 0.0; var b = 0.0
        for (i in 0 until LONG) { val v = all[from + i] * hann[i]; a += v * x; b += v * y; val n = x * c - y * s; y = x * s + y * c; x = n }
        return doubleArrayOf(a, b)
    }

    /** The pitch in [recent], or null when nothing in it repeats. */
    private fun pitch(): Double? {
        val lowest = hz(only ?: instrument.strings.min()) * 2.0.pow(-REACH / 12); val highest = hz(only ?: instrument.strings.max()) * 2.0.pow(REACH / 12)
        re.fill(0.0); im.fill(0.0); for (i in recent.indices) re[i] = recent[i].toDouble()
        Fft.transform(re, im)
        for (i in 0 until SIZE) { re[i] = re[i] * re[i] + im[i] * im[i]; im[i] = 0.0 }
        Fft.transform(re, im)
        var energy = 2 * recent.sumOf { it.toDouble() * it }
        for (lag in 0 until LAGS) {
            if (lag > 0) { val a = recent[lag - 1].toDouble(); val b = recent[WINDOW - lag].toDouble(); energy -= a * a + b * b }
            same[lag] = if (energy > 1e-12) 2 * re[lag] / SIZE / energy else 0.0
        }
        // the best of every hump after the first dip; the first that is nearly as good as the best is the period
        val last = minOf(LAGS - 2, (sampleRate / lowest).toInt() + 1); val peaks = ArrayList<Int>()
        var i = 1; while (i < last && same[i] > 0) i++
        while (i < last) {
            while (i < last && same[i] <= 0) i++
            var top = i; while (i < last && same[i] > 0) { if (same[i] > same[top]) top = i; i++ }
            if (top < last && same[top] > 0 && top >= sampleRate / highest && same[top] >= same[top - 1] && same[top] >= same[top + 1]) peaks += top
        }
        val best = peaks.maxOfOrNull { same[it] } ?: return null
        if (best < CLEAR) return null
        var period = exact(peaks.first { same[it] >= NEARLY * best })
        // many periods on, the same small error in finding the hump counts for less
        var k = 2
        while (k * period < LAGS - 3) {
            val from = (k * period - period / 8).toInt(); val to = minOf(LAGS - 2, (k * period + period / 8).toInt() + 1)
            val top = (from..to).maxBy { same[it] }
            if (top == from || top == to || same[top] < CLEAR) break
            period = exact(top) / k; k++
        }
        return (sampleRate / period).takeIf { it in lowest..highest }
    }
    private fun exact(at: Int): Double { val a = same[at - 1]; val b = same[at]; val c = same[at + 1]; val d = a - 2 * b + c; return at + if (d < 0) 0.5 * (a - c) / d else 0.0 }
    private fun median(v: List<Double>) = v.sorted()[v.size / 2]

    companion object {
        /** How close is in tune, in cents. */
        const val TOLERANCE = 5.0
        private const val HOP = 1024
        private const val WINDOW = 5760
        private const val LONG = 8192
        private const val LAGS = 2400
        private const val SIZE = 8192
        private const val RUMBLE_HZ = 40.0
        private const val SOUND_DB = 8.0
        /** A bow can hold a note for long: the room's level is followed up very slowly. */
        private const val CREEP_DB = 0.004
        /** Semitones a string may be off. */
        private const val REACH = 6.0
        private const val CLEAR = 0.8
        private const val NEARLY = 0.93
        private const val JUMP_CENTS = 60.0
        private const val SMOOTH = 5
        private const val SMOOTH_BOW = 11
        private const val SMOOTH_PLUCK = 15
        private const val PLUCK_DB = 7.0
        /** Looks after a pluck before the pitch counts: 0.15 s. */
        private const val SETTLE = 7
        private const val LATE = 3
        private const val STOP_LOOKS = 8
        private const val STOP_DB = 12.0
        private const val STRAYS = 3
        private const val PARTIALS = 5
        private const val WEAK = 0.1
        private const val CLEARLY = 4.0
        private const val ENOUGH = 3
        private const val STEADY = 14
        private const val STEADY_CENTS = 3.0
        /** Looks without a pitch before it counts as silence: a fifth of a second. */
        private const val PATIENCE = 9
    }
}
