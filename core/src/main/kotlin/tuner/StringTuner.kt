package tuner

import kotlinx.serialization.Serializable
import kotlin.math.abs

/** What the wizard shows for the string at hand. */
@Serializable
data class StringView(
    val tuning: Tuning = Tuning(),
    val phase: StringTuner.Phase = StringTuner.Phase.TUNE,
    val blows: Int = 0,
    val hint: StringTuner.Hint? = null,
    /** Several strings sounding, never said of one alone: true when they are heard to beat, false when still, null when it cannot be told. */
    val beating: Boolean? = null,
    /** The string against the one it is matched to. */
    val unison: Unison? = null,
    /** The same at the end of the strikes before this one, latest last, + is sharp; only where the side was known. */
    val trail: List<Double> = emptyList(),
    /** [unison] is still that of the strike before. */
    val unisonOld: Boolean = false,
    /** Rough pass: how far above its place the string is aimed. [tuning] is told from the aim. */
    val aim: Double = 0.0,
    /** Rough pass: where the string stood when first struck, from its place. */
    val found: Double? = null,
)

/**
 * Brings one string to its place on [curve]. In tune is not enough: a string that has only just been pulled there
 * slips at the first loud chord. So it must be read in tune, struck firmly, and read in tune again.
 *
 * [byEar]: the string sounds with those tuned before it and is only listened to, never judged. [reference] is where the
 * first string of the key was read, in cents from the curve; with it the app can tell which way to turn.
 * With [raise] this is a rough pass: near is enough, no test blows, and the aim lies above the string's place.
 */
class StringTuner(val midi: Int, curve: Curve, private val byEar: Boolean = false, reference: Double? = null, ownBeat: Double? = null, private val raise: Raise? = null) {
    enum class Phase { TUNE, BLOWS, READY }
    enum class Hint { MOVED, STUCK, TOO_SHARP, NOT_HEARD, ODD_KEY }

    private val tolerance = tolerance(midi, raise != null)
    private var near = 0
    private val firstLooks = ArrayList<Double>()
    /** The first moments after a strike wander by themselves, longer in the bass. */
    private val settling = if (midi < 60) 35 else 20
    private val tuner = FreeTuner().apply { this.curve = curve; farFlat = raise != null; lockedMidi = midi; alone = !byEar }
    val aboveRoomDb get() = tuner.aboveRoomDb
    var view = StringView(tuner.state, aim = if (byEar) 0.0 else raise?.aim(null) ?: 0.0)
        private set

    private val pair = reference?.takeIf { byEar }?.let { UnisonReader(midi, curve, it, ownBeat, raise != null) }
    /** A string sounding alone is listened to for a beat of its own. */
    private val solo = if (byEar) null else UnisonReader(midi, curve, 0.0)
    internal val heardAlone get() = solos.map { "%.1f:%s".format(it.main, it.second?.let { s -> "%.1f".format(s) }) }
    private val solos = ArrayList<UnisonReader.Solo>()
    /** Where its own second pitch lies, in cents from the main one. Only strikes at the pitch it stands at now count, and most must agree. */
    val ownBeat: Double? get() {
        val all = solos + listOfNotNull(solo?.solo()); val now = all.lastOrNull() ?: return null
        val here = all.filter { abs(it.main - now.main) < 1.5 }.takeLast(6); val heard = here.mapNotNull { it.second }.sorted()
        if (heard.size < 2 || heard.size * 2 <= here.size) return null
        val middle = heard[heard.size / 2]
        return middle.takeIf { heard.count { abs(it - middle) < 0.7 } * 2 > here.size }
    }
    private var hops = 0
    private var hopsSince = 0
    /** [StringView.unison] is of this strike. */
    private var fresh = false
    private var strike = 0
    private var heard = false
    private val now = ArrayList<Double>()
    private val loudness = ArrayList<Double>()
    /** The reading of each strike before this one. */
    private val before = ArrayList<Double>()
    private var unheard = 0
    /** Strikes that count towards the next decision start here in [before]. */
    private var since = 0

    fun push(samples: FloatArray): StringView {
        for (from in samples.indices step FreeTuner.HOP) hear(samples.copyOfRange(from, minOf(from + FreeTuner.HOP, samples.size)))
        return view
    }

    private fun hear(part: FloatArray) {
        val heardNow = tuner.push(part)
        if (raise != null && !byEar) look(heardNow)
        val t = if (view.aim == 0.0) heardNow else heardNow.copy(cents = heardNow.cents?.minus(view.aim))
        pair?.push(part); solo?.push(part)
        if (t.strikes != strike) {
            if (now.size >= READINGS) before += median(now) // too short to read: a thump, or damped at once
            strike = t.strikes; now.clear(); loudness.clear(); heard = false; unheard++
            pair?.struck(tuner.samplesSinceStrike)
            solo?.let { s -> if (hopsSince > SOLO_RING) s.solo()?.let { solos += it }; s.struck(tuner.samplesSinceStrike) }
            hopsSince = 0
            if (fresh) view.unison?.let { u -> if (u.side != 0) view = view.copy(trail = (view.trail + u.side * u.apart).takeLast(TRAIL)) }
            fresh = false
        }
        hopsSince++
        val cents = t.cents
        if (!t.sounding || cents == null) {
            view = view.copy(tuning = t, hint = if (unheard > PATIENCE) Hint.NOT_HEARD else view.hint)
            return
        }
        var (_, phase, blows, hint) = view
        if (!heard) { heard = true; unheard = 0; if (hint == Hint.NOT_HEARD) hint = null; if (phase == Phase.BLOWS) blows++ }
        if (t.fine) now += cents
        t.levelDb?.let { loudness += it }

        if (byEar) {
            val beat = beating() ?: view.beating.takeIf { now.size < settling }
            val unison = if (pair != null && hops++ % UNISON_EVERY == 0) (pair.read()?.also { fresh = true } ?: view.unison.takeIf { fresh || hopsSince < FORGET }) else view.unison
            view = view.copy(tuning = t, hint = hint, beating = beat, unison = unison, unisonOld = unison != null && !fresh)
            return
        }
        val inTune = abs(cents) <= tolerance
        if (raise != null) {
            near = if (inTune) near + 1 else 0
            phase = if (near >= NEAR_HOPS) Phase.READY else if (inTune && phase == Phase.READY) Phase.READY else Phase.TUNE
        } else when (phase) {
            Phase.TUNE -> if (sure(t) && inTune) { phase = Phase.BLOWS; blows = 0; hint = null; since = before.size + 1 }
            Phase.BLOWS -> if (sure(t)) {
                if (!inTune) { phase = Phase.TUNE; hint = if (blows > 0) Hint.MOVED else null; since = before.size }
                else if (blows >= BLOWS) phase = Phase.READY
            }
            Phase.READY -> if (sure(t) && !inTune) { phase = Phase.TUNE; hint = Hint.MOVED; since = before.size }
        }
        if (phase == Phase.TUNE) hint = when {
            oddKey() -> Hint.ODD_KEY
            cents > (if (raise != null) FAR_SHARP_ROUGH else FAR_SHARP) -> Hint.TOO_SHARP
            stuck(cents) -> Hint.STUCK
            hint == Hint.MOVED && !(t.fine && inTune) -> Hint.MOVED
            else -> null
        }
        view = view.copy(tuning = t, phase = phase, blows = blows, hint = hint)
    }

    /**
     * Judged over the whole ring. Two strings a cent apart stand still for a second or more between their beats, so a
     * steady moment proves nothing: "still" takes a long ring with no movement at all. Strings further apart beat too
     * fast for the pitch to follow, but then the loudness swings: one string alone only ever dies away.
     */
    private fun beating(): Boolean? {
        val ring = now.drop(settling)
        if (ring.size < READINGS) return null
        val moved = ring.max() - ring.min()
        val swing = louderAgain(loudness.drop(settling))
        return if (moved > BEAT_CENTS || swing > BEAT_DB) true
        else if (ring.size >= LONG_RING && moved < STILL_CENTS && swing < STILL_DB) false else null
    }

    /** The most the sound has grown after a quieter moment, in dB. */
    private fun louderAgain(db: List<Double>): Double {
        var quietest = Double.MAX_VALUE; var most = 0.0
        for (v in db) { quietest = minOf(quietest, v); most = maxOf(most, v - quietest) }
        return most
    }

    /** The reading can be relied on. A short string never stands still long enough, so there two strikes must agree. */
    private fun sure(t: Tuning): Boolean {
        if (t.steady) return true
        if (midi < SHORT || now.size < READINGS || before.size <= since) return false
        return abs(before.last() - median(now)) <= tolerance
    }

    /** Where the string stood before anyone touched it settles how high to aim. */
    private fun look(t: Tuning) {
        if (view.found != null || !t.sounding || t.cents == null) return
        firstLooks += t.cents
        // a bass string wanders by ten cents before it settles; the top ones have died away by then
        if (firstLooks.size < if (midi >= TOP) NEAR_HOPS else settling + NEAR_HOPS) return
        val found = raise!!.known ?: median(firstLooks.takeLast(NEAR_HOPS))
        view = view.copy(found = found, aim = raise.aim(found)); now.clear()
    }

    /** Far from where its neighbours were found: the key beside it, more likely than not. */
    private fun oddKey(): Boolean {
        val around = raise?.nearby?.takeIf { it.size >= 2 && raise.known == null }?.let(::median) ?: return false
        return view.found?.let { abs(it - around) > ODD_CENTS && abs(view.aim + (view.tuning.cents ?: 0.0) - it) < 15 } ?: false
    }

    /** Struck again and again, still off, and not moving at all: the lever may be on another string's pin. */
    private fun stuck(cents: Double): Boolean {
        val last = before.drop(since).takeLast(STUCK_STRIKES)
        return last.size == STUCK_STRIKES && abs(cents) > 2 * tolerance && last.all { abs(it - cents) < STUCK_CENTS }
    }

    private fun median(v: List<Double>) = v.sorted()[v.size / 2]

    companion object {
        const val BLOWS = 2
        /** How close is in tune, in cents. The shortest strings ring too briefly for a finer promise. */
        fun tolerance(midi: Int, rough: Boolean = false) = if (rough) Raise.TOLERANCE else if (midi >= TOP) 3.0 else 1.5
        private const val NEAR_HOPS = 10
        private const val ODD_CENTS = 70.0
        private const val FAR_SHARP_ROUGH = 15.0
        /** C6 and C7. */
        private const val SHORT = 84
        private const val TOP = 96
        private const val READINGS = 3
        /** Three looks a second: each costs the phone some work. */
        private const val UNISON_EVERY = 14
        private const val TRAIL = 3
        private const val SOLO_RING = 50
        /** The last strike's answer stands this long while the new one is worked out: half a second. */
        private const val FORGET = 26
        private const val PATIENCE = 6
        private const val STUCK_STRIKES = 5
        private const val STUCK_CENTS = 0.8
        private const val FAR_SHARP = 25.0
        /** About a second and a half. */
        private const val LONG_RING = 70
        private const val BEAT_CENTS = 1.0
        private const val STILL_CENTS = 0.4
        private const val BEAT_DB = 3.0
        private const val STILL_DB = 1.0
    }
}
