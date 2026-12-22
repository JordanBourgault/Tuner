package tuner

import at.clavierhaus.claviertuner.measure.PartialMap
import at.clavierhaus.claviertuner.measure.PhaseReader
import at.clavierhaus.claviertuner.measure.StringMeasure
import at.clavierhaus.claviertuner.tuning.KeyIdentifier
import at.clavierhaus.claviertuner.tuning.Notes
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** What the screen shows. [cents]: + is sharp. [fine] false: a quick estimate, good to a few cents. */
@Serializable
data class Tuning(
    val midi: Int? = null,
    val cents: Double? = null,
    val fine: Boolean = false,
    /** The reading has stopped moving. A string beating against its neighbours never gets there. */
    val steady: Boolean = false,
    val sounding: Boolean = false,
    val locked: Boolean = false,
    /** How many times something has been struck so far. */
    val strikes: Int = 0,
    /** Loudness of the partial listened to at this very moment, in dB, unsmoothed: strings that differ make it swing. */
    val levelDb: Double? = null,
)

/**
 * Free tuning: hears a note, names it, says how far it is from its target. No Android in here.
 * Feed it the microphone with [push]; it answers once per [HOP] samples. Not thread-safe.
 */
class FreeTuner(private val sampleRate: Int = 48_000) {
    /** The pitch of A4. Changing it moves every target. */
    var a4Hz: Double = 440.0
        set(v) { if (v != field) { field = v; startNote(note) } }

    /** The piano's own targets; null for plain equal temperament on [a4Hz]. */
    var curve: Curve? = null
        set(v) { if (v !== field) { field = v; if (v != null) a4Hz = v.a4Hz; startNote(note) } }

    /** Listen for this note only, however far off it is; null follows whatever is played. */
    var lockedMidi: Int? = null
        set(v) { if (v != field) { field = v; startNote(v ?: note); state = Tuning(midi = v ?: note, locked = v != null, strikes = strikes) } }

    /** Locked on a string that may stand up to three semitones flat, on a piano long untuned. */
    var farFlat = false

    /** Locked on a string that sounds by itself, the others muted: read by several of its overtones, and held when the damper falls. */
    var alone = false
        set(v) { if (v != field) { field = v; startNote(note) } }
    private var lone: LoneString? = null
    /** The latest readings of [lone], to go back to where the string stood before the damper touched it. */
    private val told = ArrayDeque<Double>()

    var state = Tuning()
        private set

    private val finder = KeyIdentifier(sampleRate, WINDOW)
    private val topNotes = TopNotes(sampleRate)
    private val recent = FloatArray(HISTORY)
    private val hop = FloatArray(HOP)
    private var filled = 0

    private val levels = ArrayDeque<Double>()
    private var floorDb = Double.NaN
    /** Since the last bang. */
    val samplesSinceStrike get() = minOf(hopsSinceStrike, 1000) * HOP
    /** How far the sound of this moment stands above the room, in dB. */
    val aboveRoomDb get() = if (levels.isEmpty()) 0.0 else levels.last() - floorDb
    private var hopsSinceStrike = Int.MAX_VALUE / 2

    private var strikes = 0
    private var note: Int? = null
    private var lastGuess: Int? = null
    private var agreeing = 0
    private val roughHz = ArrayList<Double>()
    private val stiffness = ArrayList<Double>()
    private val topHz = ArrayList<Double>()
    private var topNote = false
    private var reader: PhaseReader? = null
    private var readerPartial = 1
    private val fineCents = ArrayDeque<Double>()
    private var hopsSinceFine = 0
    /** How long the last reading stands while none comes. The reader starts over at any bang, also one that was not the string. */
    private var patience = STALE_HOPS
    private var levelDb: Double? = null
    /** Something was struck; how loud the string was just before. Whether it was the string will show in its own partial. */
    private var levelBefore: Double? = null
    private var soundBefore = 0.0

    fun push(samples: FloatArray): Tuning {
        for (s in samples) {
            hop[filled++] = s
            if (filled == HOP) { filled = 0; step() }
        }
        return state
    }

    private fun targetHz(midi: Int) = curve?.f1(midi) ?: (a4Hz * 2.0.pow((midi - Notes.MIDI_A4) / 12.0))

    private fun step() {
        recent.copyInto(recent, 0, HOP); hop.copyInto(recent, HISTORY - HOP)
        val db = 10 * log10(hop.sumOf { it.toDouble() * it } / HOP + 1e-14)
        // while something rings the room cannot be heard, so what was known of it stands
        floorDb = if (floorDb.isNaN()) db else minOf(floorDb + if (hopsSinceStrike < RINGING_HOPS) FLOOR_CREEP_DB else FLOOR_RISE_DB, db)
        val struck = levels.size == STRIKE_LOOKBACK && db - levels.max() >= STRIKE_DB && db - floorDb >= SOUND_DB
        val quieter = levels.maxOrNull() ?: db
        levels.addLast(db); if (levels.size > STRIKE_LOOKBACK) levels.removeFirst()
        // a note once heard is followed further down than a new one is looked for
        val sounding = db - floorDb >= if (state.sounding && fineCents.size >= MIN_FINE && hopsSinceFine < patience) FOLLOW_DB else SOUND_DB
        hopsSinceStrike++
        if (struck) {
            hopsSinceStrike = 0; lone?.struck()
            val lock = lockedMidi
            // locked on a string that is being read: a creak of the lever or the thump of a key must not wipe that out
            if (lock != null && lock < TopNotes.LOWEST_MIDI && reader != null && hopsSinceFine < patience) { if (levelBefore == null) levelBefore = partialDb(HISTORY - PARTIAL_WINDOW - HOP); soundBefore = quieter; patience = CLICK_HOPS }
            else { levelBefore = null; newStrike() }
        }
        levelBefore?.let { before ->
            // a click is over by the time the window has left it behind, a string goes on ringing
            if (hopsSinceStrike >= FIRST_LOOK_HOPS && (partialDb(HISTORY - PARTIAL_WINDOW) >= before + STRUCK_PARTIAL_DB || db >= soundBefore + STRUCK_PARTIAL_DB)) { levelBefore = null; newStrike() }
            else if (hopsSinceStrike > NAMING_HOPS) levelBefore = null
        }
        if (sounding) {
            findTopNote()
            if (!topNote && hopsSinceStrike >= FIRST_LOOK_HOPS && hopsSinceStrike % LOOK_EVERY_HOPS == 0) findNote()
        }
        readFine()
        show(sounding)
    }

    private fun newStrike() {
        strikes++; patience = STALE_HOPS; told.clear()
        lastGuess = null; topHz.clear(); roughHz.clear(); stiffness.clear(); fineCents.clear(); topNote = false
    }

    /** How loud the partial listened to is in [recent] from [from] on. */
    private fun partialDb(from: Int): Double {
        val w = 2 * PI * (reader?.targetHz ?: return -200.0) / sampleRate; var a = 0.0; var b = 0.0
        for (n in 0 until PARTIAL_WINDOW) { val v = recent[from + n] * (0.5 - 0.5 * cos(2 * PI * n / PARTIAL_WINDOW)); a += v * cos(w * n); b += v * sin(w * n) }
        return 10 * log10(a * a + b * b + 1e-20)
    }

    /** The top octave, only in the short moment it rings. */
    private fun findTopNote() {
        if (hopsSinceStrike !in TOP_FROM_HOPS..TOP_TO_HOPS) return
        val lock = lockedMidi
        if (lock != null && lock < TopNotes.LOWEST_MIDI) return
        val hz = topNotes.find(recent, lock?.let { targetHz(it) }, 2.0.pow((if (farFlat) FAR_REACH_CENTS else LOCK_REACH_CENTS) / 1200)) ?: return
        val midi = lock ?: Notes.nearestMidi(hz, a4Hz)
        if (topHz.isNotEmpty() && abs(Notes.centsOff(hz, median(topHz))) > TOP_AGREE_CENTS) topHz.clear()
        topHz += hz
        if (topHz.size < 2) return
        if (!topNote || midi != note) { startNote(midi); topNote = true }
        roughHz.clear(); roughHz += topHz
    }

    private fun findNote() {
        val lock = lockedMidi
        if (lock != null) {
            val peaks = finder.peaksOf(recent, HISTORY - WINDOW)?.first ?: return
            // a string far off its pitch is looked for where it may be, not only where it should be
            val fit = (if (farFlat) FAR_SEARCH_CENTS else LOCK_SEARCH_CENTS).map { finder.fit(peaks, lock, a4Hz * 2.0.pow(it / 1200)) }
                .filter { it.score >= KeyIdentifier.MIN_SCORE && Notes.centsOff(it.f1, targetHz(lock)) in -(if (farFlat) FAR_REACH_CENTS else LOCK_REACH_CENTS)..LOCK_REACH_CENTS }
                .maxByOrNull { it.score } ?: return
            // the overtones of a lower note fit this one perfectly: make sure it is not that note being played
            val heard = finder.identify(recent, a4Hz)
            val stands = lock + (Notes.centsOff(fit.f1, targetHz(lock)) / 100).roundToInt()
            if (heard != null && heard.midi - stands in OVERTONES_BELOW) return
            accept(lock, fit.f1, fit.b)
            return
        }
        val fit = finder.identify(recent, a4Hz) ?: run { lastGuess = null; return }
        agreeing = if (fit.midi == lastGuess) agreeing + 1 else 1
        lastGuess = fit.midi
        val current = note
        val believed = when {
            fit.midi == current -> true
            // just struck: two looks must agree, one can be fooled by a creak
            hopsSinceStrike <= NAMING_HOPS -> agreeing >= 2
            // No fresh strike. A fading string is easily taken for its own overtone, and the thump of a
            // released key for a low note; only a clear, lasting, unrelated sound is a new note.
            else -> agreeing >= UNSTRUCK_LOOKS && fit.score >= UNSTRUCK_SCORE && levels.last() - floorDb >= UNSTRUCK_DB &&
                (current == null || fit.midi - current !in OVERTONES)
        }
        if (believed) accept(fit.midi, fit.f1, fit.b)
    }

    private fun accept(midi: Int, f1: Double, b: Double) {
        if (midi != note) startNote(midi)
        roughHz += f1; if (roughHz.size > 5) roughHz.removeAt(0)
        stiffness += b
        val rough = median(roughHz)
        lone?.lookAt(Notes.centsOff(rough, targetHz(midi)), told.isNotEmpty() && hopsSinceFine < 3)
        val k = PartialMap.listening(midi)
        val at = k * rough * StringMeasure.ratio(k, median(stiffness))
        val r = reader
        // the reader hears about 20 cents around where it is pointed, so point it at the string, not at the target
        if (r == null || readerPartial != k) { reader = PhaseReader(sampleRate, at); readerPartial = k }
        else if (abs(Notes.centsOff(at, r.targetHz)) > REAIM_CENTS) { r.retarget(at); if (lone == null) fineCents.clear() }
    }

    private fun startNote(midi: Int?) {
        note = midi
        reader = null; fineCents.clear(); roughHz.clear(); stiffness.clear(); topNote = false; hopsSinceFine = 0; levelBefore = null; told.clear()
        val c = curve; lone = if (alone && midi != null && c != null && lockedMidi == midi && midi < TopNotes.LOWEST_MIDI) LoneString(midi, c, sampleRate) else null
    }

    private fun readFine() {
        lone?.let { l ->
            hopsSinceFine++
            val c = l.read(recent, minOf(hopsSinceStrike, 1000) * HOP)
            if (c != null) { fineCents.addLast(c); told.addLast(c); if (told.size > LoneString.LOOKBACK + 4) told.removeFirst(); if (fineCents.size > STEADY_HOPS) fineCents.removeFirst(); hopsSinceFine = 0; if (hopsSinceStrike > 3) patience = STALE_HOPS }
        }
        val r = reader ?: return
        val midi = note ?: return
        if (lone == null) hopsSinceFine++
        levelDb = null
        val reading = r.push(hop) ?: return
        if (!reading.shown || stiffness.isEmpty()) return
        levelDb = 10 * log10(reading.rawPower + 1e-20)
        if (lone != null) return
        val target = curve?.partialHz(midi, readerPartial)
            ?: (readerPartial * targetHz(midi) * StringMeasure.ratio(readerPartial, median(stiffness)))
        fineCents.addLast(Notes.centsOff(reading.hz, target)); if (fineCents.size > STEADY_HOPS) fineCents.removeFirst()
        hopsSinceFine = 0; if (hopsSinceStrike > 3) patience = STALE_HOPS
    }

    private fun show(sounding: Boolean) {
        val midi = note ?: return
        val locked = lockedMidi != null
        if (lone?.damped == true) {
            // the needle stays where the string stood, not where the damper pushed it
            state = state.copy(midi = midi, cents = told.firstOrNull()?.takeIf { state.sounding } ?: state.cents, steady = false, sounding = false, locked = locked, strikes = strikes); return
        }
        if (!sounding) { state = state.copy(midi = midi, sounding = false, locked = locked, strikes = strikes); return }
        val fineNow = fineCents.size >= MIN_FINE && hopsSinceFine < patience
        state = when {
            // a moment more and it can be read properly; the first guess is ten cents out
            !fineNow && lone != null && hopsSinceStrike < PATIENT_HOPS -> state.copy(midi = midi, steady = false, sounding = false, locked = locked, strikes = strikes)
            fineNow -> {
                val s = fineCents.sorted()
                Tuning(midi, median(fineCents.takeLast(MIN_FINE * 2)), true, s.size == STEADY_HOPS && s[s.size - 3] - s[2] <= STEADY_CENTS, true, locked, strikes, levelDb)
            }
            roughHz.isNotEmpty() -> Tuning(midi, Notes.centsOff(median(roughHz), targetHz(midi)), topNote && topHz.size >= 3, false, true, locked, strikes)
            // something sounds, but not (yet) a note we know: what was read before stays, dimmed
            else -> state.copy(midi = midi, steady = false, sounding = false, locked = locked, strikes = strikes)
        }
    }

    private fun median(v: List<Double>): Double = v.sorted().let { (it[it.size / 2] + it[(it.size - 1) / 2]) / 2 }

    companion object {
        const val HOP = 1024
        private const val WINDOW = 16384
        private const val HISTORY = WINDOW
        private const val STRIKE_LOOKBACK = 5
        private const val STRIKE_DB = 6.0
        private const val SOUND_DB = 10.0
        /** The room's level is followed down at once and up by about 2 dB a second. */
        private const val FLOOR_RISE_DB = 0.04
        /** The same under a ringing note, for about nine seconds after a strike. */
        private const val FLOOR_CREEP_DB = 0.004
        private const val RINGING_HOPS = 420
        private const val FOLLOW_DB = 3.0
        private const val STRUCK_PARTIAL_DB = 3.0
        private const val PARTIAL_WINDOW = 4096
        private const val FIRST_LOOK_HOPS = 5
        private const val PATIENT_HOPS = 14
        private const val LOOK_EVERY_HOPS = 3
        /** About half a second. */
        private const val NAMING_HOPS = 24
        private const val UNSTRUCK_LOOKS = 5
        private const val UNSTRUCK_SCORE = 0.85
        private const val UNSTRUCK_DB = 20.0
        /** Semitones from a string to its partials 2 to 6, and back down. */
        private val OVERTONES_BELOW = setOf(-12, -19, -24, -28, -31)
        private val OVERTONES = setOf(12, 19, 24, 28, 31, -12, -19, -24, -28, -31)
        private const val TOP_FROM_HOPS = 5
        private const val TOP_TO_HOPS = 13
        private const val TOP_AGREE_CENTS = 12.0
        private val LOCK_SEARCH_CENTS = listOf(0.0, -50.0, 50.0, -100.0, 100.0)
        private const val LOCK_REACH_CENTS = 150.0
        private val FAR_SEARCH_CENTS = LOCK_SEARCH_CENTS + listOf(-150.0, -200.0, -250.0, -300.0)
        private const val FAR_REACH_CENTS = 320.0
        private const val REAIM_CENTS = 8.0
        private const val MIN_FINE = 4
        private const val STALE_HOPS = 12
        private const val CLICK_HOPS = 70
        private const val STEADY_HOPS = 20
        private const val STEADY_CENTS = 1.0
    }
}
