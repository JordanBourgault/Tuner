package tuner.app

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.media.AudioManager
import android.os.Build
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import tuner.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class MicrophoneState { OFF, RAW, PROCESSED, FAILED }

/** Where the user is: MENU is the main menu, HOME the pianos. The learn wizard's steps are in the order they are walked. */
enum class Place(val listens: Boolean = false) { MENU, INSTRUMENT(true), HOME, FREE(true), DETAILS, LAYOUT, PITCH(true), SAMPLE(true), RESULT, TUNE_INTRO, TUNE(true), TUNE_END }

/** Debug recording under way. */
data class Recording(val seconds: Int = 0, val marks: Int = 0, val failure: String? = null)
/** Debug recordings on the phone. */
data class Takes(val count: Int = 0, val bytes: Long = 0)

data class AppState(
    val place: Place = Place.MENU,
    /** The one being tuned, other than a piano; its string and reading are in [tuning]. */
    val instrument: Instrument? = null,
    val bowed: Boolean = false,
    /** The note the phone plays now, instead of listening. */
    val tone: Int? = null,
    val volumeOff: Boolean = false,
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
    /** Debug builds can record what they hear. */
    val canRecord: Boolean = false,
    val recording: Recording? = null,
    val takes: Takes = Takes(),
    /** Which build this is. */
    val version: String = "",
) {
    /** The microphone rests. */
    val quiet get() = tone != null
}

class AppModel(app: Application) : AndroidViewModel(app) {
    private val saved = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val store = PianoStore(File(app.filesDir, "pianos"))
    // not in the backup, and out of other apps' reach
    private val takesFolder = File(app.noBackupFilesDir, "takes")
    private val _state = MutableStateFlow(AppState(canRecord = app.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0, takes = takes(), version = app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty(), pianos = store.all(), a4Hz = saved.getFloat("a4", 440f).toDouble()))
    val state = _state.asStateFlow()

    // Fed by the microphone's thread, changed by the screen's: every access holds [ears].
    private val ears = Any()
    private var tuner: FreeTuner? = null
    private var instrumentTuner: InstrumentTuner? = null
    private var check: PitchCheck? = null
    private var sampler: StringSampler? = null
    private var stringTuner: StringTuner? = null
    private var take: TakeWriter? = null

    private val speaker = Speaker()
    /** Samples still to ignore: the end of the phone's own note, which would read as perfectly in tune. */
    private var deaf = 0
    private val microphone: Microphone = Microphone(::hear) { stopListening(); _state.update { it.copy(microphone = MicrophoneState.FAILED) } }

    fun listen() {
        _state.update { it.copy(microphone = MicrophoneState.OFF) }
        microphone.start()
        _state.update { if (it.microphone == MicrophoneState.FAILED) it else it.copy(microphone = if (microphone.raw) MicrophoneState.RAW else MicrophoneState.PROCESSED) }
        note("microphone ${_state.value.microphone}")
    }
    fun stopListening() { microphone.stop(); note("microphone stopped") }
    override fun onCleared() { microphone.stop(); speaker.stop(); synchronized(ears) { take?.close(); take = null } }

    // ---- Debug recording ----

    private fun takes() = takesFolder.listFiles { f -> f.isDirectory }.orEmpty().let { l -> Takes(l.size, l.sumOf { t -> t.listFiles().orEmpty().sumOf { it.length() } }) }

    /** From the main menu only, so that a recording always starts before anything is listened for. */
    fun record(on: Boolean) = synchronized(ears) {
        take?.close(); take = null
        if (on && _state.value.canRecord) {
            val started = runCatching { TakeWriter(File(takesFolder, SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()))) }
            take = started.getOrNull()?.also { it.line(event = "start ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, version ${_state.value.version}") }
            _state.update { it.copy(recording = Recording(failure = started.exceptionOrNull()?.message)) }
        } else _state.update { it.copy(recording = null, takes = takes()) }
    }
    /** The user says that what is on screen at this moment is not right. */
    fun mark(what: String) = synchronized(ears) { take?.line(event = "mark: $what"); _state.update { it.copy(recording = it.recording?.run { copy(marks = marks + 1) }) } }
    fun deleteTakes() { record(false); takesFolder.deleteRecursively(); _state.update { it.copy(takes = takes()) } }
    private fun note(event: String) = synchronized(ears) { take?.line(event = event); Unit }
    private fun listening(l: Listening) { take?.line(piano = _state.value.piano, listening = l) }

    /** Sound from the microphone goes to whoever is on screen. */
    fun hear(samples: FloatArray): Unit = synchronized(ears) {
        if (_state.value.quiet) return // it would hear itself, and be delighted
        if (deaf > 0) { deaf -= samples.size; return }
        take?.let { t ->
            t.sound(samples)
            val seconds = (t.samples / Microphone.RATE).toInt()
            _state.value.recording?.let { r -> if (r.seconds != seconds || r.failure != t.failure) _state.update { it.copy(recording = r.copy(seconds = seconds, failure = t.failure)) } }
        }
        tuner?.let { t -> val now = t.push(samples); if (now != _state.value.tuning) take?.line(tuning = now); _state.update { it.copy(tuning = now) } }
        instrumentTuner?.let { t -> val now = t.push(samples); if (now != _state.value.tuning) { take?.line(tuning = now); _state.update { it.copy(tuning = now) } } }
        stringTuner?.let { t -> val now = t.push(samples); if (now != _state.value.string) take?.line(string = now); if (now != _state.value.string) _state.update { it.copy(string = now) } }
        check?.let { c ->
            c.push(samples)
            if (c.heard.size != _state.value.heard.size) _state.update { it.copy(heard = c.heard) }
            if (c.next == null) { check = null; keep { it.copy(pitchCheck = c.heard) } }
        }
        sampler?.let { s ->
            s.push(samples)
            val result = s.result
            if (result != null) sampled(result) else if (s.step != _state.value.samplingStep) take?.line(event = "sampling ${s.step}").also { _ -> _state.update { it.copy(samplingStep = s.step) } }
        }
        Unit
    }

    // ---- Going places ----

    private fun go(place: Place, change: (AppState) -> AppState = { it }) = synchronized(ears) {
        speaker.stop(); if (_state.value.tone != null) deaf = AFTER_TONE
        tuner = null; instrumentTuner = null; check = null; sampler = null; stringTuner = null
        _state.update { change(it).copy(place = place, tone = null) }
        val s = _state.value
        note("place $place")
        if (!place.listens) listening(Listening("nothing"))
        when (place) {
            Place.FREE -> tuner = FreeTuner(Microphone.RATE).apply { a4Hz = s.a4Hz; curve = s.curve }.also { t -> _state.update { it.copy(tuning = t.state) }; listening(Listening("free", s.a4Hz, midi = Take.ON_CURVE.takeIf { s.curve != null })) }
            Place.INSTRUMENT -> instrumentTuner = InstrumentTuner(s.instrument!!, Microphone.RATE).apply { a4Hz = s.a4Hz; bowed = s.bowed }.also { t -> _state.update { it.copy(tuning = t.state) }; listening(Listening("instrument", s.a4Hz, instrument = s.instrument, bowed = s.bowed)) }
            Place.PITCH -> restartCheck()
            Place.SAMPLE -> { _state.update { it.copy(justSampled = null) }; aim(s.piano!!.missing.firstOrNull() ?: Curve.SAMPLED.first()) }
            else -> {}
        }
    }

    fun mainMenu() = go(Place.MENU) { it.copy(instrument = null, piano = null, curve = null) }
    /** One step up: from a piano's screens to the pianos, from there and from the other instruments to the main menu. */
    fun up() = if (_state.value.place == Place.HOME || _state.value.place == Place.INSTRUMENT) mainMenu() else home()
    fun home() = go(Place.HOME) { it.copy(piano = null, curve = null, pianos = store.all()) }

    /** Back one step; false when there is nowhere to go back to. */
    fun back(): Boolean {
        when (_state.value.place) {
            Place.MENU -> return false
            Place.HOME, Place.INSTRUMENT -> mainMenu()
            Place.LAYOUT -> go(Place.DETAILS)
            Place.PITCH -> if (_state.value.piano?.runs.isNullOrEmpty()) go(Place.LAYOUT) else home()
            Place.SAMPLE -> go(Place.PITCH)
            Place.TUNE_END -> home()
            else -> home()
        }
        return true
    }

    fun freeTuning(p: Piano? = null) = go(Place.FREE) { it.copy(piano = p, curve = p?.curve(), a4Hz = p?.a4Hz ?: saved.getFloat("a4", 440f).toDouble()) }

    // ---- Guitar, violin, ukulele ----

    private fun a4Of(i: Instrument) = "a4-${i.name}"
    fun tuneInstrument(i: Instrument) = go(Place.INSTRUMENT) { it.copy(instrument = i, piano = null, curve = null, a4Hz = saved.getFloat(a4Of(i), 440f).toDouble(), bowed = i == Instrument.VIOLIN && saved.getBoolean("bowed", true)) }
    /** Listen for one string only, by its note; null for all. */
    fun chooseString(midi: Int?) { playTone(null); instrument { only = midi } }
    fun playWithBow(on: Boolean) { saved.edit { putBoolean("bowed", on) }; instrument { bowed = on } }
    /** Play the note of [midi] until told otherwise: on a piano's curve where there is one. The tuner rests meanwhile. */
    fun playTone(midi: Int?) = synchronized(ears) {
        val s = _state.value; if (midi == s.tone && midi == null) return
        if (midi == null) { speaker.stop(); deaf = AFTER_TONE } else speaker.play(s.curve?.let { Tone.ofPiano(midi, it) } ?: Tone.ofString(midi, s.a4Hz))
        note("tone ${midi ?: "off"}")
        val volume = getApplication<Application>().getSystemService(AudioManager::class.java)?.getStreamVolume(AudioManager.STREAM_MUSIC)
        _state.update { it.copy(tone = midi, volumeOff = volume == 0) }
    }
    fun setInstrumentA4(hz: Double) { val v = hz.coerceIn(A4_LOW, A4_HIGH); saved.edit { putFloat(a4Of(_state.value.instrument!!), v.toFloat()) }; instrument { a4Hz = v }; _state.value.tone?.let(::playTone) }
    private fun instrument(what: InstrumentTuner.() -> Unit) = synchronized(ears) {
        instrumentTuner?.let { t -> t.what(); _state.update { it.copy(tuning = t.state, a4Hz = t.a4Hz, bowed = t.bowed) }; listening(Listening("instrument", t.a4Hz, t.only, instrument = t.instrument, bowed = t.bowed, fresh = false)) }; Unit
    }

    // ---- Free tuning ----

    fun setA4(hz: Double) {
        val v = hz.coerceIn(A4_LOW, A4_HIGH)
        saved.edit { putFloat("a4", v.toFloat()) }
        tune { a4Hz = v }; _state.value.tone?.let(::playTone)
    }
    /** Hold on to the note shown, or let go. */
    fun toggleLock() = tune { lockedMidi = if (lockedMidi != null) null else state.midi }
    /** Stay on [midi]. */
    fun hold(midi: Int) { tune { lockedMidi = midi }; if (_state.value.tone != null) playTone(midi) }
    /** The next note up or down, and stay on it. */
    fun step(by: Int) = hold(((_state.value.tuning.midi ?: 69) + by).coerceIn(KEYS))
    private fun tune(what: FreeTuner.() -> Unit) = synchronized(ears) {
        tuner?.let { t -> t.what(); _state.update { it.copy(tuning = t.state, a4Hz = t.a4Hz) }; listening(Listening("free", t.a4Hz, t.lockedMidi, fresh = false)) }; Unit
    }

    // ---- The learn wizard ----

    fun addPiano() = go(Place.DETAILS) { it.copy(piano = Piano(UUID.randomUUID().toString(), "", createdAtMs = System.currentTimeMillis()), curve = null, remeasuring = false) }

    /** Pick up where learning stopped. */
    fun continueLearning(p: Piano) {
        // far off and nothing measured yet: the advice to begin with a rough pass still stands
        val advised = p.samples.isEmpty() && PitchVerdict.of(p.pitchCheck, p.a4Hz)?.far == true
        go(if (p.pitchCheck.isEmpty() || advised) Place.PITCH else Place.SAMPLE) { it.copy(piano = p, curve = null, remeasuring = false) }
        if (advised) synchronized(ears) { check = null; _state.update { it.copy(heard = p.pitchCheck) } }
    }

    fun editPiano(change: (Piano) -> Piano) = _state.update { it.copy(piano = it.piano?.let(change)) }

    /** Change the piano and save it at once: nothing measured is ever lost. */
    private fun keep(change: (Piano) -> Piano) { editPiano(change); _state.value.piano?.let(store::save) }

    fun detailsDone() { keep { it.copy(name = it.name.trim()) }; go(Place.LAYOUT) }
    fun layoutDone() { keep { it }; go(Place.PITCH) }
    fun skipKey() = synchronized(ears) {
        check?.let { c -> c.skip(); _state.update { it.copy(heard = c.heard) }; if (c.next == null) { check = null; keep { it.copy(pitchCheck = c.heard) } } }; Unit
    }
    fun restartCheck() = synchronized(ears) { check = PitchCheck(_state.value.piano!!.a4Hz); _state.update { it.copy(heard = emptyList()) }; listening(Listening("pitch", _state.value.piano!!.a4Hz)) }
    fun useA4(hz: Double) = keep { p ->
        // what was heard is told from the new pitch, or the advice would no longer be true
        val moved = 1200 * kotlin.math.log2(hz / p.a4Hz)
        p.copy(a4Hz = hz, pitchCheck = p.pitchCheck.map { h -> h.copy(cents = h.cents?.minus(moved)) })
    }
    /** On to measuring, or to tuning when that is done already: after a rough pass. */
    fun pitchDone() { val s = _state.value; if (s.piano!!.learned && !s.remeasuring) tunePiano(s.piano) else go(Place.SAMPLE) }

    /** Measure this string, again if need be. */
    fun aim(midi: Int) = synchronized(ears) {
        sampler = StringSampler(midi, _state.value.piano!!.a4Hz)
        _state.update { it.copy(sampling = midi, samplingStep = StringSampler.Step.PLAY) }
        listening(Listening("sample", _state.value.piano!!.a4Hz, midi))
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
        _state.update { it.copy(piano = p, curve = if (p.run?.pass == Pass.ROUGH) p.roughCurve() else p.curve()) }
        val run = p.run ?: return go(Place.TUNE_INTRO)
        goTo(run.resume(p.plan))
    }
    /** What to know before starting; for a piano not measured yet too. */
    fun roughIntro() = go(Place.TUNE_INTRO)
    fun beginTuning(rough: Boolean = false) { keep { it.with(TuningRun(System.currentTimeMillis(), pass = if (rough) Pass.ROUGH else Pass.FINE)) }; tunePiano(_state.value.piano!!) }
    /** The strings have moved, so what the pitch check said is no longer true. */
    fun endRoughPass() { keep { it.with(it.run!!.copy(endedAtMs = System.currentTimeMillis())).copy(pitchCheck = emptyList()) }; go(Place.PITCH) { it.copy(curve = null, remeasuring = false) } }

    /** On to [step]; with none left, to the end. */
    private fun goTo(step: PlanStep?) {
        if (step == null) return go(Place.TUNE_END)
        if (_state.value.place != Place.TUNE) go(Place.TUNE)
        listenTo(step, false)
    }
    private fun listenTo(step: PlanStep, alone: Boolean) = synchronized(ears) {
        val byEar = step.byEar && !alone
        // where the first string of the key was read: what the others are matched to
        val first = _state.value.piano?.run?.results?.firstOrNull { it.midi == step.midi && it.string == 1 }
        val reference = first?.cents; val ownBeat = first?.ownBeat
        val raise = _state.value.piano?.takeIf { it.run?.pass == Pass.ROUGH }?.raise(step.midi)
        stringTuner = StringTuner(step.midi, _state.value.curve!!, byEar, reference, ownBeat, raise).also { t -> _state.update { it.copy(step = step, alone = alone, string = t.view) } }
        listening(Listening("string", _state.value.curve!!.a4Hz, step.midi, step, byEar, reference, ownBeat, raise))
    }
    fun checkAlone(on: Boolean) = listenTo(_state.value.step!!, on)

    /** Write down how this string ended and go to the next. */
    fun stringDone(outcome: Outcome) {
        val s = _state.value; val p = s.piano!!; val step = s.step!!; val plan = p.plan
        val cents = s.string.tuning.cents?.plus(s.string.aim).takeIf { outcome != Outcome.SKIPPED && (!step.byEar || s.alone) }
        note("done $outcome")
        val run = p.run!!.with(step, outcome, cents, System.currentTimeMillis(), if (step.byEar || outcome == Outcome.SKIPPED) null else synchronized(ears) { stringTuner?.ownBeat }, s.string.found.takeIf { step.string == 1 })
        keep { it.with(run) }
        goTo(run.next(plan, step))
    }
    fun previousString() { val plan = _state.value.piano!!.plan; plan.getOrNull(plan.indexOf(_state.value.step) - 1)?.let(::goTo) }
    fun jumpTo(midi: Int) = goTo(_state.value.piano!!.plan.first { it.midi == midi })
    fun endTuning() { keep { it.with(it.run!!.copy(endedAtMs = System.currentTimeMillis())) }; home() }
    fun seeCurve(p: Piano) = go(Place.RESULT) { it.copy(piano = p, curve = p.curve()) }
    fun delete(p: Piano) { store.delete(p.id); home() }

    companion object { const val AFTER_TONE = Microphone.RATE * 2 / 5; const val A4_LOW = 415.0; const val A4_HIGH = 466.0 }
}
