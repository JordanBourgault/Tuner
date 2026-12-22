package tuner.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tuner.*
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun DetailsScreen(p: Piano, onEdit: ((Piano) -> Piano) -> Unit, onNext: () -> Unit) = Page("Your piano", { BigButton("Next", p.name.isNotBlank(), onNext) }) {
    OutlinedTextField(p.name, { v -> onEdit { it.copy(name = v.take(60)) } }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((type, label) in listOf(PianoType.GRAND to "Grand", PianoType.UPRIGHT to "Upright")) {
            val chosen = p.type == type
            OutlinedCard({ onEdit { it.copy(type = type) } }, Modifier.weight(1f).semantics { selected = chosen }, colors = CardDefaults.cardColors(if (chosen) PianoLook.card else MaterialTheme.colorScheme.surface),
                border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) PianoLook.bright else MaterialTheme.colorScheme.outline)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) { PianoPicture(type, Modifier.size(96.dp, 84.dp)); Text(label, style = MaterialTheme.typography.titleMedium) }
            }
        }
    }
    Stepper("Pitch of A4", hz(p.a4Hz), { onEdit { it.copy(a4Hz = (it.a4Hz - 0.5).coerceAtLeast(AppModel.A4_LOW)) } }, { onEdit { it.copy(a4Hz = (it.a4Hz + 0.5).coerceAtMost(AppModel.A4_HIGH)) } })
    Quiet("440 is the usual choice. If your piano already sits a little higher or lower, the app will offer that pitch in a moment.")
}

@Composable
fun LayoutScreen(p: Piano, onEdit: ((Piano) -> Piano) -> Unit, onNext: () -> Unit, onPrevious: () -> Unit = {}) = Page("How many strings per key?", { BigButton("Next", onClick = onNext); TextButton(onPrevious) { Text("Previous step") } }) {
    val l = p.layout
    Text("Open the lid and look at the tuning pins or where the hammers strike. The lowest keys have one thick string, the next ones two, and the rest three.")
    Stepper("Last key with one string", noteName(l.lastSingle), { onEdit { it.copy(layout = l.copy(lastSingle = (l.lastSingle - 1).coerceAtLeast(20))) } }, { onEdit { it.copy(layout = l.copy(lastSingle = (l.lastSingle + 1).coerceAtMost(l.lastDouble))) } })
    Stepper("Last key with two strings", noteName(l.lastDouble), { onEdit { it.copy(layout = l.copy(lastDouble = (l.lastDouble - 1).coerceAtLeast(l.lastSingle))) } }, { onEdit { it.copy(layout = l.copy(lastDouble = (l.lastDouble + 1).coerceAtMost(60))) } })
    Quiet("The app uses this to tell you which strings to mute.")
}

@Composable
private fun Stepper(label: String, value: String, onLess: () -> Unit, onMore: () -> Unit) = Column {
    Text(label, style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onLess, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label: lower" }) { Text("−", fontSize = 20.sp) }
        Text(value, Modifier.padding(horizontal = 20.dp), fontSize = 24.sp)
        OutlinedButton(onMore, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label: higher" }) { Text("+", fontSize = 20.sp) }
    }
}

fun verdictText(v: PitchVerdict): String {
    val where = if (abs(v.average) < 1) "right at pitch" else "about ${abs(v.average).roundToInt()} cents ${if (v.average < 0) "flat" else "sharp"}"
    return "Your piano is $where. " + when (v.advice) {
        PitchVerdict.Advice.READY -> "It can be tuned in one pass."
        PitchVerdict.Advice.ROUGH_PASS_FIRST -> "It needs a quick rough pass before the fine tuning, because moving every string this far lets the first ones slip again. Measure it now; the app offers the rough pass when you start tuning."
        PitchVerdict.Advice.FAR_OFF -> "Begin with a rough pass: every string is brought near its pitch, quickly. Then it is measured and tuned properly."
        PitchVerdict.Advice.VERY_FAR_OFF -> "That is a lot, and it takes at least two rough passes. Old or rusty strings can break when raised this far. If you see rust, or a string breaks, stop and ask a technician."
    }
}

@Composable
fun PitchScreen(state: AppState, onSkip: () -> Unit, onRestart: () -> Unit, onA4: (Double) -> Unit, onNext: () -> Unit, onRetry: () -> Unit, onRough: () -> Unit = {}) {
    val next = PitchCheck.NOTES.getOrNull(state.heard.size)
    val p = state.piano!!
    if (next != null) Page("Where does it stand?", { TextButton(onSkip) { Text("Skip this key") } }) {
        Text("Play each key once and let it ring. No mutes needed.")
        BigNote(next, "Key ${state.heard.size + 1} of ${PitchCheck.NOTES.size}")
        Progress(state.heard.size / PitchCheck.NOTES.size.toFloat(), Modifier.fillMaxWidth())
        state.heard.lastOrNull()?.let { h -> Quiet(noteName(h.midi) + ": " + (h.cents?.let { "%+d cents".format(it.roundToInt()).replace('-', '−') } ?: "skipped")) }
        if (state.microphone == MicrophoneState.FAILED) NoMicrophone(onRetry)
    } else {
        val v = PitchVerdict.of(p.pitchCheck, p.a4Hz)
        Page("Where does it stand?", {
            val on = if (p.learned && !state.remeasuring) "Go on to tuning" else "Measure the strings"
            if (v?.far == true) BigButton("Start a rough pass", onClick = onRough) else BigButton(on, onClick = onNext)
            Row { if (v?.far == true) TextButton(onNext) { Text(on) }; TextButton(onRestart) { Text("Check again") } }
        }) {
            if (v == null) Text("Too few keys were heard to say. You can check again, or go on.")
            else {
                Text(verdictText(v), style = MaterialTheme.typography.titleMedium)
                v.suggestedA4?.let { a4 ->
                    Text("It sits close to A4 = ${hz(a4)}. Tuning it there moves the strings less, so the tuning holds better. Stay at ${hz(p.a4Hz)} if you play with other instruments.")
                    OutlinedButton({ onA4(a4) }, Modifier.heightIn(min = 48.dp)) { Text("Use ${hz(a4)}") }
                }
                v.lowA4?.let { a4 ->
                    Text("Or tune it low, at A4 = ${hz(a4)}. The strings move much less, which is kinder to an old piano, but it will not match other instruments or recordings.")
                    OutlinedButton({ onA4(a4) }, Modifier.heightIn(min = 48.dp)) { Text("Use ${hz(a4)}") }
                }
                for (h in p.pitchCheck) h.cents?.let { c -> if (abs(c - v.average) > 25) Text("${noteName(h.midi)} stands apart from the rest, by ${abs(c - v.average).roundToInt()} cents.", color = Off) }
            }
            Quiet("A4 = ${hz(p.a4Hz)}")
        }
    }
}

@Composable
private fun BigNote(midi: Int, over: String) = Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
    Quiet(over)
    Text(noteName(midi), fontSize = 96.sp, lineHeight = 104.sp, fontWeight = FontWeight.Light)
}

fun muteText(strings: Int) = when (strings) {
    1 -> "This key has a single string. Nothing to mute."
    2 -> "Mute one of its two strings."
    else -> "Mute two of its three strings, so that only one sounds."
}
fun samplingText(s: StringSampler.Step) = when (s) {
    StringSampler.Step.PLAY -> "Play it and let it ring."
    StringSampler.Step.LISTENING -> "Listening…"
    StringSampler.Step.AGAIN, StringSampler.Step.DONE -> "Good. Once more, to be sure."
    StringSampler.Step.DIFFERENT -> "That was not the same as before. Check that only one string sounds, and play again."
    StringSampler.Step.UNCLEAR -> "I could not hear this key clearly. Check the key and the mutes, and play a little louder."
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SampleScreen(state: AppState, onAim: (Int) -> Unit, onDone: () -> Unit, onRetry: () -> Unit) {
    val p = state.piano!!
    Page("Measure the strings", { if (p.learned) BigButton("Done", onClick = onDone) }) {
        BigNote(state.sampling, "${Curve.SAMPLED.size - p.missing.size} of ${Curve.SAMPLED.size} done")
        Text(muteText(p.layout.strings(state.sampling)), style = MaterialTheme.typography.titleMedium)
        Text(samplingText(state.samplingStep), color = if (state.samplingStep == StringSampler.Step.DIFFERENT || state.samplingStep == StringSampler.Step.UNCLEAR) Off else InTune, style = MaterialTheme.typography.titleMedium)
        if (state.microphone == MicrophoneState.FAILED) NoMicrophone(onRetry)
        state.justSampled?.takeIf { state.samplingStep == StringSampler.Step.PLAY }?.let { Quiet("${noteName(it)} is measured. Move the mutes.") }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (m in Curve.SAMPLED) { val done = m !in p.missing; FilterChip(m == state.sampling, { onAim(m) }, { Text(noteName(m) + if (done) " ✓" else "") }) }
        }
        Quiet("Any order works: tap a key to go to it, or to measure it again.")
    }
}

@Composable
fun ResultScreen(p: Piano, curve: Curve, onTune: () -> Unit, onFree: () -> Unit) = Page(p.name, {
    BigButton(if (p.run != null) "Continue tuning" else "Tune this piano", onClick = onTune)
    TextButton(onFree) { Text("Free tuning") }
}) {
    Text("This is your piano's own tuning. It is saved.", style = MaterialTheme.typography.titleMedium)
    CurvePicture(curve)
    Text("The lowest key belongs ${abs(curve.stretch(21)).roundToInt()} cents ${side(curve.stretch(21))} plain equal temperament, and the highest ${abs(curve.stretch(108)).roundToInt()} cents ${side(curve.stretch(108))} it. Real strings are stiff, and this is what makes octaves sound clean on yours.")
    Quiet("A4 = ${hz(p.a4Hz)}")
}
private fun side(c: Double) = if (c < 0) "below" else "above"

@Composable
private fun CurvePicture(curve: Curve) {
    val line = MaterialTheme.colorScheme.outline
    val ends = "Curve from ${curve.stretch(21).roundToInt()} cents at A0 to ${curve.stretch(108).roundToInt()} at C8"
    Column {
        Canvas(Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = ends }) {
            val values = KEYS.map { curve.stretch(it).toFloat() }
            val low = minOf(values.min(), -10f); val high = maxOf(values.max(), 10f)
            fun x(i: Int) = size.width * i / (values.size - 1)
            fun y(v: Float) = 8.dp.toPx() + (size.height - 16.dp.toPx()) * (high - v) / (high - low)
            drawLine(line, Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx())
            val path = Path().apply { values.forEachIndexed { i, v -> if (i == 0) moveTo(x(i), y(v)) else lineTo(x(i), y(v)) } }
            drawPath(path, InTune, style = Stroke(3.dp.toPx()))
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { for (n in listOf("A0", "A4", "C8")) Quiet(n) }
    }
}
