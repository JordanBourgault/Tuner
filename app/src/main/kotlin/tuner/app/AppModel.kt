package tuner.app

import android.app.Application
import android.content.Context
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import tuner.*
import java.io.File
import java.util.UUID

enum class MicrophoneState { OFF, RAW, PROCESSED, FAILED }

/** Where the user is. The learn wizard's steps are in the order they are walked. */
enum class Place(val listens: Boolean = false) { HOME, FREE(true), DETAILS, LAYOUT, PITCH(true), SAMPLE(true), RESULT, TUNE_INTRO, TUNE(true), TUNE_END }

data class AppState(
    val place: Place = Place.HOME,
    val pianos: List<Piano> = emptyList(),
    /** The piano being learned or played; null in free tuning without one. */
    val piano: Piano? = null,
    /** Its curve, or null until it is learned. */
    val curve: Curve? = null,
    val tuning: Tuning = Tuning(),
    val a4Hz: Double = 440.0,
    val microphone: MicrophoneState = MicrophoneState.OFF,
    /** Pitch check so far. */
    val heard: List<Heard> = emptyList(),
    /** The string being sampled. */
    val sampling: Int = 0,
    val samplingStep: StringSampler.Step = StringSampler.Step.PLAY,
    /** The key measured just before, shown for a moment as done. */
    val justSampled: Int? = null,
    /** Every string was already in when the wizard was opened. */
    val remeasuring: Boolean = false,
    /** The string being tuned, and what is heard of it. */
    val step: PlanStep? = null,
    val string: StringView = StringView(),
    /** A by-ear string checked by itself with the app instead. */
    val alone: Boolean = false,
)

class AppModel(app: Application) : AndroidViewModel(app) {
    private val saved = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val store = PianoStore(File(app.filesDir, "pianos"))
    private val _state = MutableStateFlow(AppState(pianos = store.all(), a4Hz = saved.getFloat("a4", 440f).toDouble()))
    val state = _state.asStateFlow()

    // Fed by the microphone's thread, changed by the screen's: every access holds [ears].
    private val ears = Any()
    private var tuner: FreeTuner? = null
    private var check: PitchCheck? = null
    private var sampler: StringSampler? = null
    private var stringTuner: StringTuner? = null

    private val microphone: Microphone = Microphone(::hear) { stopListening(); _state.update { it.copy(microphone = MicrophoneState.FAILED) } }

    fun listen() {
        _state.update { it.copy(microphone = MicrophoneState.OFF) }
        microphone.start()
        _state.update { if (it.microphone == MicrophoneState.FAILED) it else it.copy(microphone = if (microphone.raw) MicrophoneState.RAW else MicrophoneState.PROCESSED) }
    }
    fun stopListening() { microphone.stop() }
    override fun onCleared() = microphone.stop()

    /** Sound from the microphone goes to whoever is on screen. */
    fun hear(samples: FloatArray): Unit = synchronized(ears) {
        tuner?.let { t -> val now = t.push(samples); _state.update { it.copy(tuning = now) } }
        stringTuner?.let { t -> val now = t.push(samples); if (now != _state.value.string) _state.update { it.copy(string = now) } }
        check?.let { c ->
            c.push(samples)
            if (c.heard.size != _state.value.heard.size) _state.update { it.copy(heard = c.heard) }
            if (c.next == null) { check = null; keep { it.copy(pitchCheck = c.heard) } }
        }
        sampler?.let { s ->
            s.push(samples)
            val result = s.result
            if (result != null) sampled(result) else if (s.step != _state.value.samplingStep) _state.update { it.copy(samplingStep = s.step) }
        }
        Unit
    }

    // ---- Going places ----

    private fun go(place: Place, change: (AppState) -> AppState = { it }) = synchronized(ears) {
        tuner = null; check = null; sampler = null; stringTuner = null
        _state.update { change(it).copy(place = place) }
        val s = _state.value
        when (place) {
            Place.FREE -> tuner = FreeTuner(Microphone.RATE).apply { a4Hz = s.a4Hz; curve = s.curve }.also { t -> _state.update { it.copy(tuning = t.state) } }
            Place.PITCH -> restartCheck()
            Place.SAMPLE -> { _state.update { it.copy(justSampled = null) }; aim(s.piano!!.missing.firstOrNull() ?: Curve.SAMPLED.first()) }
            else -> {}
        }
    }

    fun home() = go(Place.HOME) { it.copy(piano = null, curve = null, pianos = store.all()) }

    /** Back one step; false when there is nowhere to go back to. */
    fun back(): Boolean {
        when (_state.value.place) {
            Place.HOME -> return false
            Place.LAYOUT -> go(Place.DETAILS)
            Place.PITCH -> go(Place.LAYOUT)
            Place.SAMPLE -> go(Place.PITCH)
            Place.TUNE_END -> home()
            else -> home()
        }
        return true
    }

    fun freeTuning(p: Piano? = null) = go(Place.FREE) { it.copy(piano = p, curve = p?.curve(), a4Hz = p?.a4Hz ?: saved.getFloat("a4", 440f).toDouble()) }

    // ---- Free tuning ----

    fun setA4(hz: Double) {
        val v = hz.coerceIn(A4_LOW, A4_HIGH)
        saved.edit { putFloat("a4", v.toFloat()) }
        tune { a4Hz = v }
    }
    /** Hold on to the note shown, or let go. */
    fun toggleLock() = tune { lockedMidi = if (lockedMidi != null) null else state.midi }
    /** The next note up or down, and stay on it. */
    fun step(by: Int) = tune { lockedMidi = ((lockedMidi ?: state.midi ?: 69) + by).coerceIn(KEYS) }
    private fun tune(what: FreeTuner.() -> Unit) = synchronized(ears) {
        tuner?.let { t -> t.what(); _state.update { it.copy(tuning = t.state, a4Hz = t.a4Hz) } }; Unit
    }

    // ---- The learn wizard ----

    fun addPiano() = go(Place.DETAILS) { it.copy(piano = Piano(UUID.randomUUID().toString(), "", createdAtMs = System.currentTimeMillis()), curve = null, remeasuring = false) }

    /** Pick up where learning stopped. */
    fun continueLearning(p: Piano) = go(if (p.pitchCheck.isEmpty()) Place.PITCH else Place.SAMPLE) { it.copy(piano = p, curve = null, remeasuring = false) }

    fun editPiano(change: (Piano) -> Piano) = _state.update { it.copy(piano = it.piano?.let(change)) }

    /** Change the piano and save it at once: nothing measured is ever lost. */
    private fun keep(change: (Piano) -> Piano) { editPiano(change); _state.value.piano?.let(store::save) }

    fun detailsDone() { keep { it.copy(name = it.name.trim()) }; go(Place.LAYOUT) }
    fun layoutDone() { keep { it }; go(Place.PITCH) }
    fun skipKey() = synchronized(ears) {
        check?.let { c -> c.skip(); _state.update { it.copy(heard = c.heard) }; if (c.next == null) { check = null; keep { it.copy(pitchCheck = c.heard) } } }; Unit
    }
    fun restartCheck() = synchronized(ears) { check = PitchCheck(_state.value.piano!!.a4Hz); _state.update { it.copy(heard = emptyList()) } }
    fun useA4(hz: Double) = keep { p ->
        // what was heard is told from the new pitch, or the advice would no longer be true
        val moved = 1200 * kotlin.math.log2(hz / p.a4Hz)
        p.copy(a4Hz = hz, pitchCheck = p.pitchCheck.map { h -> h.copy(cents = h.cents?.minus(moved)) })
    }
    fun pitchDone() = go(Place.SAMPLE)

    /** Measure this string, again if need be. */
    fun aim(midi: Int) = synchronized(ears) {
        sampler = StringSampler(midi, _state.value.piano!!.a4Hz)
        _state.update { it.copy(sampling = midi, samplingStep = StringSampler.Step.PLAY) }
    }
    private fun sampled(s: Sample) {
        keep { it.with(s) }
        _state.update { it.copy(justSampled = s.midi) }
        // the strings still missing first; when measuring again, on up the keyboard
        val next = _state.value.piano!!.missing.firstOrNull() ?: Curve.SAMPLED.firstOrNull { _state.value.remeasuring && it > s.midi }
        if (next != null) aim(next) else showResult()
    }
    fun showResult() = go(Place.RESULT) { it.copy(curve = it.piano?.curve()) }

    /** New measurements move every target, so a tuning under way ends here. */
    fun measureAgain(p: Piano) {
        val ended = p.run?.let { r -> p.with(r.copy(endedAtMs = System.currentTimeMillis())).also(store::save) } ?: p
        go(Place.PITCH) { it.copy(piano = ended, curve = null, remeasuring = true) }
    }

    // ---- The tuning wizard ----

    /** Begin, or go on where it was left. */
    fun tunePiano(p: Piano) {
        _state.update { it.copy(piano = p, curve = p.curve()) }
        val run = p.run ?: return go(Place.TUNE_INTRO)
        goTo(run.resume(tuningPlan(p.layout)))
    }
    fun beginTuning() { keep { it.with(TuningRun(System.currentTimeMillis())) }; tunePiano(_state.value.piano!!) }

    /** On to [step]; with none left, to the end. */
    private fun goTo(step: PlanStep?) {
        if (step == null) return go(Place.TUNE_END)
        if (_state.value.place != Place.TUNE) go(Place.TUNE)
        listenTo(step, false)
    }
    private fun listenTo(step: PlanStep, alone: Boolean) = synchronized(ears) {
        val byEar = step.byEar && !alone
        // where the first string of the key was read: what the others are matched to
        val reference = _state.value.piano?.run?.results?.firstOrNull { it.midi == step.midi && it.string == 1 }?.cents
        stringTuner = StringTuner(step.midi, _state.value.curve!!, byEar, reference).also { t -> _state.update { it.copy(step = step, alone = alone, string = t.view) } }
    }
    fun checkAlone(on: Boolean) = listenTo(_state.value.step!!, on)

    /** Write down how this string ended and go to the next. */
    fun stringDone(outcome: Outcome) {
        val s = _state.value; val p = s.piano!!; val step = s.step!!; val plan = tuningPlan(p.layout)
        val cents = s.string.tuning.cents.takeIf { outcome != Outcome.SKIPPED && (!step.byEar || s.alone) }
        val run = p.run!!.with(step, outcome, cents, System.currentTimeMillis())
        keep { it.with(run) }
        goTo(run.next(plan, step))
    }
    fun previousString() { val plan = tuningPlan(_state.value.piano!!.layout); plan.getOrNull(plan.indexOf(_state.value.step) - 1)?.let(::goTo) }
    fun jumpTo(midi: Int) = goTo(tuningPlan(_state.value.piano!!.layout).first { it.midi == midi })
    fun endTuning() { keep { it.with(it.run!!.copy(endedAtMs = System.currentTimeMillis())) }; home() }
    fun seeCurve(p: Piano) = go(Place.RESULT) { it.copy(piano = p, curve = p.curve()) }
    fun delete(p: Piano) { store.delete(p.id); home() }

    companion object { const val A4_LOW = 415.0; const val A4_HIGH = 466.0 }
}
