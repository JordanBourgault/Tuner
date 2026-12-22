package tuner.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tuner.Curve
import tuner.Pass
import tuner.Piano
import java.util.Locale

@Composable
fun App(state: AppState, model: AppModel) = Column(Modifier.fillMaxSize()) {
    state.recording?.let { RecordingBand(it, model::mark) }
    Box(Modifier.weight(1f).then(if (state.recording != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) { Screen(state, model) }
}

@Composable
private fun Screen(state: AppState, model: AppModel) = when (state.place) {
    Place.HOME -> HomeScreen(state.pianos, model::addPiano, { model.freeTuning() }, { if (it.learned || it.run != null) model.tunePiano(it) else model.continueLearning(it) }, { model.freeTuning(it) }, model::seeCurve, model::measureAgain, model::delete, state.version) { if (state.canRecord) RecordingCard(state.recording != null, state.takes, model::record, model::deleteTakes) }
    Place.FREE -> FreeTuningScreen(state, model::setA4, model::toggleLock, model::step, model::listen)
    Place.DETAILS -> DetailsScreen(state.piano!!, model::editPiano, model::detailsDone)
    Place.LAYOUT -> LayoutScreen(state.piano!!, model::editPiano, model::layoutDone)
    Place.PITCH -> PitchScreen(state, model::skipKey, model::restartCheck, model::useA4, model::pitchDone, model::listen) { model.roughIntro() }
    Place.SAMPLE -> SampleScreen(state, model::aim, model::showResult, model::listen)
    Place.RESULT -> ResultScreen(state.piano!!, state.curve!!, { model.tunePiano(state.piano) }, { model.freeTuning(state.piano) }, model::home)
    Place.TUNE_INTRO -> TuneIntroScreen(state.piano!!, model::beginTuning)
    Place.TUNE -> TuneScreen(state, model::stringDone, model::previousString, model::jumpTo, model::checkAlone, model::listen)
    Place.TUNE_END -> TuneEndScreen(state.piano!!, model::jumpTo, { if (state.piano.run?.pass == Pass.ROUGH) model.endRoughPass() else model.endTuning() }, model::home)
}

/** A page that scrolls when it must, with what to do next at the foot. */
@Composable
internal fun Page(title: String, foot: @Composable ColumnScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 560.dp).fillMaxSize().safeDrawingPadding().padding(24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
            if (title.isNotEmpty()) Text(title, style = MaterialTheme.typography.headlineMedium)
            body()
        }
        Column(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally, foot)
    }
}

@Composable
internal fun Quiet(text: String) = Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
internal fun BigButton(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled) { Text(text) }

internal fun hz(v: Double) = String.format(Locale.US, "%.1f Hz", v)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(pianos: List<Piano>, onAdd: () -> Unit, onFree: () -> Unit, onOpen: (Piano) -> Unit, onFreeWith: (Piano) -> Unit, onCurve: (Piano) -> Unit, onAgain: (Piano) -> Unit, onDelete: (Piano) -> Unit, version: String = "", more: @Composable () -> Unit = {}) {
    var deleting by remember { mutableStateOf<Piano?>(null) }
    var again by remember { mutableStateOf<Piano?>(null) }
    Page("Your pianos", {
        BigButton("Add a piano", onClick = onAdd)
        OutlinedButton(onFree, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Free tuning without a piano") }
        if (version.isNotEmpty()) Text("Version $version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }) {
        if (pianos.isEmpty()) Quiet("Every piano needs its own tuning. Add yours and the app measures a few strings to work it out. That takes about ten minutes, once.")
        for (p in pianos) key(p.id) {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().clickable { onOpen(p) }.padding(16.dp)) {
                    Text(p.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val run = p.run
                    Quiet(if (run?.pass == Pass.ROUGH) "A4 = ${hz(p.a4Hz)}. Rough pass: ${run.keysDone(p.plan).size} of 88 keys. Tap to go on." else if (p.learned) "A4 = ${hz(p.a4Hz)}. " + (if (run != null) "${run.keysDone(p.plan).size} of 88 keys tuned. Tap to go on." else "Tap to tune it.") else "${Curve.SAMPLED.size - p.missing.size} of ${Curve.SAMPLED.size} strings measured. Tap to go on.")
                }
                FlowRow(Modifier.padding(horizontal = 4.dp)) {
                    if (p.learned) { TextButton({ onFreeWith(p) }) { Text("Free tuning") }; TextButton({ onCurve(p) }) { Text("Curve") }; TextButton({ again = p }) { Text("Measure again") } }
                    TextButton({ deleting = p }) { Text("Delete") }
                }
            }
        }
        more()
    }
    deleting?.let { p -> Ask("Delete ${p.name}?", "Its measurements are lost.", "Delete", { deleting = null }) { deleting = null; onDelete(p) } }
    again?.let { p -> Ask("Measure ${p.name} again?", "Each string you measure replaces the old one. The rest stay as they are." + if (p.run != null) " The tuning under way ends, because its targets may move." else "", "Measure", { again = null }) { again = null; onAgain(p) } }
}

@Composable
internal fun Ask(title: String, text: String, yes: String, onNo: () -> Unit, onYes: () -> Unit) =
    AlertDialog(onNo, { TextButton(onYes) { Text(yes) } }, dismissButton = { TextButton(onNo) { Text("Cancel") } }, title = { Text(title) }, text = { Text(text) })
