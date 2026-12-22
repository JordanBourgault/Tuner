package tuner.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tuner.Curve
import tuner.Pass
import tuner.Piano
import tuner.PianoType
import java.util.Locale

@Composable
fun App(state: AppState, model: AppModel) = Box(Modifier.fillMaxSize()) {
    if (state.place != Place.MENU) Backdrop(state.instrument, state.piano?.type ?: PianoType.GRAND)
    Frame(state, model)
}

@Composable
private fun Frame(state: AppState, model: AppModel) = Column(Modifier.fillMaxSize()) {
    var choosing by rememberSaveable(state.place) { mutableStateOf(false) }
    val menu = state.place != Place.MENU
    state.recording?.let { RecordingBand(it, model::mark) }
    Column(Modifier.weight(1f).then(if (state.recording != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
        if (menu) TopBar(model::up, state.place != Place.HOME && state.place != Place.INSTRUMENT) {
            when (state.place) {
                Place.TUNE -> TextButton({ choosing = true }) { Text("Choose key") }
                Place.FREE -> TextButton({ choosing = true }) { Text("Choose note") }
                Place.DETAILS, Place.LAYOUT, Place.PITCH, Place.SAMPLE -> if (state.piano?.learned == false && state.piano.runs.isEmpty()) Box(Modifier.padding(end = 12.dp)) { Quiet("Step ${state.place.ordinal - Place.DETAILS.ordinal + 1} of 4") }
                else -> {}
            }
        }
        Box(Modifier.weight(1f).then(if (menu) Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Top)) else Modifier)) { Screen(state, model) { choosing = true } }
    }
    if (choosing && state.place == Place.FREE) KeyChooser("Choose a note", state.tuning.midi, null, { choosing = false }) { choosing = false; model.hold(it) }
    val run = state.piano?.run
    if (choosing && state.place == Place.TUNE && run != null) {
        val plan = state.piano.plan; val done = remember(run) { run.keysDone(plan) }; val skipped = remember(run) { run.skipped(plan).map { it.midi }.toSet() }
        KeyChooser("Choose a key", state.step?.midi, { if (it in done) KeyMark.TUNED else if (it in skipped) KeyMark.SKIPPED else KeyMark.NONE }, { choosing = false }) { choosing = false; model.jumpTo(it) }
    }
}

@Composable
private fun Screen(state: AppState, model: AppModel, onChoose: () -> Unit) = when (state.place) {
    Place.MENU -> MenuScreen(model::home, model::tuneInstrument, state.version) { if (state.canRecord) RecordingCard(state.recording != null, state.takes, model::record, model::deleteTakes) }
    Place.INSTRUMENT -> InstrumentScreen(state, model::chooseString, model::setInstrumentA4, model::listen, model::playWithBow) { model.playTone(if (it == state.tone) null else it) }
    Place.HOME -> HomeScreen(state.pianos, model::addPiano, { model.freeTuning() }, { if (it.learned || it.run != null) model.tunePiano(it) else model.continueLearning(it) }, { model.freeTuning(it) }, model::seeCurve, model::measureAgain, model::delete)
    Place.FREE -> FreeTuningScreen(state, model::setA4, model::toggleLock, model::step, model::listen, onChoose) { model.playTone(if (state.tone == null) state.tuning.midi else null) }
    Place.DETAILS -> DetailsScreen(state.piano!!, model::editPiano, model::detailsDone)
    Place.LAYOUT -> LayoutScreen(state.piano!!, model::editPiano, model::layoutDone) { model.back() }
    Place.PITCH -> PitchScreen(state, model::skipKey, model::restartCheck, model::useA4, model::pitchDone, model::listen) { model.roughIntro() }
    Place.SAMPLE -> SampleScreen(state, model::aim, model::showResult, model::listen)
    Place.RESULT -> ResultScreen(state.piano!!, state.curve!!, { model.tunePiano(state.piano) }, { model.freeTuning(state.piano) })
    Place.TUNE_INTRO -> TuneIntroScreen(state.piano!!, model::beginTuning)
    Place.TUNE -> TuneScreen(state, model::stringDone, model::previousString, onChoose, model::checkAlone, model::listen)
    Place.TUNE_END -> TuneEndScreen(state.piano!!, model::jumpTo, { if (state.piano.run?.pass == Pass.ROUGH) model.endRoughPass() else model.endTuning() })
}

/** A page that scrolls when it must, with what to do next at the foot. */
@Composable
internal fun Page(title: String, foot: @Composable ColumnScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().safeDrawingPadding().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 16.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
            if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.headlineMedium)
            body()
        }
        Column(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally, foot)
    }
}

@Composable
internal fun Progress(part: Float, modifier: Modifier) = LinearProgressIndicator({ part }, modifier, color = InTune, trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {})

@Composable
internal fun Quiet(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled) { Text(text, fontSize = 16.sp) }


internal fun hz(v: Double) = String.format(Locale.US, "%.1f Hz", v)

@Composable
fun HomeScreen(pianos: List<Piano>, onAdd: () -> Unit, onFree: () -> Unit, onOpen: (Piano) -> Unit, onFreeWith: (Piano) -> Unit, onCurve: (Piano) -> Unit, onAgain: (Piano) -> Unit, onDelete: (Piano) -> Unit) {
    var deleting by remember { mutableStateOf<Piano?>(null) }
    var again by remember { mutableStateOf<Piano?>(null) }
    Page("Your pianos", {
        // with a piano there, tuning it is what one comes for
        if (pianos.isEmpty()) BigButton("Add a piano", onClick = onAdd) else OutlinedButton(onAdd, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Add a piano", fontSize = 16.sp) }
        TextButton(onFree, Modifier.heightIn(min = 48.dp)) { Text("Free tuning without a piano") }
    }) {
        if (pianos.isEmpty()) Quiet("Every piano needs its own tuning. Add yours and the app measures a few strings to work it out. That takes about ten minutes, once.")
        for (p in pianos) key(p.id) { PianoCard(p, { onOpen(p) }, { onFreeWith(p) }, { onCurve(p) }, { again = p }, { deleting = p }) }
    }
    deleting?.let { p -> Ask("Delete ${p.name}?", "Its measurements are lost.", "Delete", { deleting = null }) { deleting = null; onDelete(p) } }
    again?.let { p -> Ask("Measure ${p.name} again?", "Each string you measure replaces the old one. The rest stay as they are." + if (p.run != null) " The tuning under way ends, because its targets may move." else "", "Measure", { again = null }) { again = null; onAgain(p) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PianoCard(p: Piano, onOpen: () -> Unit, onFree: () -> Unit, onCurve: () -> Unit, onAgain: () -> Unit, onDelete: () -> Unit) = Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(PianoLook.card)) {
    val run = p.run; val done = remember(p) { run?.keysDone(p.plan)?.size ?: 0 }
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            PianoPicture(p.type, Modifier.padding(end = 16.dp).size(56.dp, 64.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Quiet(when {
                    run?.pass == Pass.ROUGH -> "Rough pass: $done of 88 keys"
                    run != null -> "$done of 88 keys tuned"
                    p.learned -> "Measured, ready to tune"
                    else -> "${Curve.SAMPLED.size - p.missing.size} of ${Curve.SAMPLED.size} strings measured"
                })
                Quiet("A4 = ${hz(p.a4Hz)}")
            }
            Box {
                TextButton({ open = true }, Modifier.semantics { contentDescription = "More for ${p.name}" }) { Text("More") }
                DropdownMenu(open, { open = false }) {
                    if (p.learned) { DropdownMenuItem({ Text("See its curve") }, { open = false; onCurve() }); DropdownMenuItem({ Text("Measure again") }, { open = false; onAgain() }) }
                    DropdownMenuItem({ Text("Delete") }, { open = false; onDelete() })
                }
            }
        }
        if (run != null) Progress(done / 88f, Modifier.fillMaxWidth())
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onOpen, Modifier.heightIn(min = 48.dp)) { Text(if (run != null) "Continue tuning" else if (p.learned) "Tune" else "Continue measuring") }
            if (p.learned) OutlinedButton(onFree, Modifier.heightIn(min = 48.dp)) { Text("Free tuning") }
        }
    }
}

@Composable
internal fun Ask(title: String, text: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) =
    AlertDialog(onNo, { TextButton(onYes) { Text(yes) } }, dismissButton = { TextButton(onNo) { Text("Cancel") } }, title = { Text(title) }, text = { Text(text) })
