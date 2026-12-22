package tuner.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tuner.Instrument
import tuner.InstrumentTuner
import tuner.Tuning
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** The note without its octave: what a player calls the string. */
private fun letter(midi: Int) = noteName(midi).trimEnd { it.isDigit() }

@Composable
fun MenuScreen(onPiano: () -> Unit, onInstrument: (Instrument) -> Unit, version: String = "", more: @Composable () -> Unit = {}) = Page("What are you tuning?", {
    if (version.isNotEmpty()) Text("Version $version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}) {
    Choice("Piano", "String by string", null, PianoLook, onPiano)
    for (i in Instrument.entries) Choice(i.label, i.strings.joinToString("  ") { letter(it) }, i, i.look) { onInstrument(i) }
    more()
}

@Composable
private fun Choice(name: String, about: String, picture: Instrument?, look: Look, onClick: () -> Unit) = Card(onClick, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = CardDefaults.cardColors(look.card)) {
    Box(Modifier.fillMaxWidth().height(112.dp)) {
        CardPicture(picture, Modifier.matchParentSize())
        Column(Modifier.align(Alignment.CenterStart).padding(start = 24.dp)) { Text(name, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface); Text(about, color = look.bright) }
    }
}

/** As shown: in whole cents. */
private fun inTune(cents: Double?) = cents != null && abs(cents.roundToInt()) <= InstrumentTuner.TOLERANCE

/** What to do, in words. */
fun instrumentAdvice(t: Tuning): String { val c = t.cents; return when {
    c == null -> if (t.sounding) "Listening" else if (t.midi == null) "Play a string" else "Play the ${letter(t.midi!!)} string"
    c < -FAR -> "Much too low. Tighten slowly."
    c > FAR -> "Much too high. Loosen."
    inTune(c) -> "In tune"
    c < 0 -> "Flat: tighten"
    else -> "Sharp: loosen"
} }
private const val FAR = 100.0

/** [onString]: listen for that string only, or with null for all. [onTone]: hear it from the phone, or stop that. */
@Composable
fun InstrumentScreen(state: AppState, onString: (Int?) -> Unit, onA4: (Double) -> Unit, onRetry: () -> Unit, onBow: (Boolean) -> Unit = {}, onTone: (Int) -> Unit = {}) {
    val i = state.instrument ?: return
    val reading: @Composable () -> Unit = { if (state.tone != null) ToneShown(i, state, state.tone) else StringReading(i, state.tuning) }
    val controls: @Composable (Dp) -> Unit = { Strings(i, state, it, onString, onTone, onBow, onA4, onRetry) }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1.2f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.Center, Alignment.CenterHorizontally) { reading() }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { controls(64.dp) }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Text(i.label, style = MaterialTheme.typography.titleMedium, color = i.look.bright)
            reading()
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) { controls(if (this@BoxWithConstraints.maxHeight > 640.dp) 120.dp else 60.dp) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BowOrPluck(bowed: Boolean, onBow: (Boolean) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.width(240.dp)) {
    listOf("Bow" to true, "Pluck" to false).forEachIndexed { n, (text, on) -> SegmentedButton(bowed == on, { onBow(on) }, SegmentedButtonDefaults.itemShape(n, 2), icon = {}) { Text(text, maxLines = 1) } }
}

@Composable
private fun ToneShown(i: Instrument, state: AppState, m: Int) = Column(Modifier.glow(true, i.look.bright), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(letter(m), fontSize = 112.sp, lineHeight = 120.sp, fontWeight = FontWeight.Light)
    Quiet("String ${i.strings.size - i.strings.indexOf(m)}, ${noteName(m)}")
    Spacer(Modifier.height(16.dp))
    Text(hz(state.a4Hz * 2.0.pow((m - 69) / 12.0)), fontSize = 40.sp, color = i.look.bright)
    Text("Playing", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (state.volumeOff) Text("The phone's media volume is off. Turn it up.", color = Off, textAlign = TextAlign.Center)
}

@Composable
private fun StringReading(i: Instrument, t: Tuning) {
    val c = t.cents
    val colour = if (c == null) MaterialTheme.colorScheme.onSurfaceVariant else if (inTune(c)) InTune else Off
    Column(Modifier.glow(t.sounding && inTune(c)).alpha(if (t.sounding || c == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(t.midi?.let(::letter) ?: "–", fontSize = 112.sp, lineHeight = 120.sp, fontWeight = FontWeight.Light)
        Quiet(t.midi?.let { "String ${i.strings.size - i.strings.indexOf(it)}, ${noteName(it)}" } ?: "")
        Meter(c, colour, InstrumentTuner.TOLERANCE, height = 96.dp, calm = true)
        Spacer(Modifier.height(12.dp))
        Text(c?.roundToInt()?.let { "${if (it > 0) "+" else if (it < 0) "−" else ""}${abs(it)} cents" } ?: "–", fontSize = 40.sp, color = colour)
        Text(instrumentAdvice(t), style = MaterialTheme.typography.headlineSmall, color = colour, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Strings(i: Instrument, state: AppState, long: Dp, onString: (Int?) -> Unit, onTone: (Int) -> Unit, onBow: (Boolean) -> Unit, onA4: (Double) -> Unit, onRetry: () -> Unit) {
    val t = state.tuning; val tone = state.tone; val only = t.midi?.takeIf { t.locked }
    val colour = if (tone != null) i.look.bright else if (inTune(t.cents)) InTune else Off
    Column(Modifier.widthIn(max = 480.dp)) {
    Box(Modifier.fillMaxWidth().height(long)) {
        LiveStrings(i, tone ?: t.midi?.takeIf { t.sounding }, tone, colour, Modifier.matchParentSize())
        Row(Modifier.matchParentSize(), Arrangement.spacedBy(6.dp)) {
            i.strings.forEachIndexed { n, m -> Box(Modifier.weight(1f).fillMaxHeight().clip(MaterialTheme.shapes.large).clickable(role = Role.Button) { onTone(m) }.semantics { contentDescription = "${if (m == tone) "Stop" else "Hear"} string ${i.strings.size - n}, ${noteName(m)}" }) }
        }
    }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        i.strings.forEachIndexed { n, m ->
            val body: @Composable RowScope.() -> Unit = { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(letter(m), fontSize = 20.sp); Text("${i.strings.size - n}", style = MaterialTheme.typography.bodySmall) } }
            val shape = Modifier.weight(1f).heightIn(min = 64.dp).semantics { contentDescription = "String ${i.strings.size - n}, ${noteName(m)}"; selected = m == only && tone == null }
            // filled: only this one is listened for; tinted: the one heard just now
            if (m == only && tone == null) Button({ onString(null) }, shape, shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(4.dp), content = body)
            else if (tone == null && m == t.midi && t.sounding) FilledTonalButton({ onString(m) }, shape, shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(4.dp), content = body)
            else OutlinedButton({ onString(m) }, shape, shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(4.dp), content = body)
        }
    }
    }
    Text(if (tone != null) "Tap the string again to stop and go on tuning." else if (only != null) "Tuning this string only. Tap its letter again for all of them." else "Tap a string to hear it, or its letter to tune only that one.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    if (i == Instrument.VIOLIN) BowOrPluck(state.bowed, onBow)
    PitchOfA(state.a4Hz, onA4)
    if (state.microphone == MicrophoneState.FAILED) NoMicrophone(onRetry)
}

/** A4 up and down by half a hertz; a tap on it offers the usual ones, and a slider for longer ways. */
@Composable
internal fun PitchOfA(a4: Double, onA4: (Double) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ onA4(a4 - 0.5) }, Modifier.semantics { contentDescription = "Lower A4" }) { Text("−", fontSize = 24.sp) }
        OutlinedButton({ asking = true }, Modifier.heightIn(min = 48.dp)) { Text("A4 = ${hz(a4)}", style = MaterialTheme.typography.titleMedium) }
        TextButton({ onA4(a4 + 0.5) }, Modifier.semantics { contentDescription = "Raise A4" }) { Text("+", fontSize = 24.sp) }
    }
    if (asking) AskA4(a4, { asking = false }, onA4)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskA4(now: Double, onClose: () -> Unit, onA4: (Double) -> Unit) = AlertDialog(onClose, { TextButton(onClose) { Text("Done") } }, title = { Text("Pitch of A4") }, text = {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton({ onA4(now - 0.5) }, Modifier.semantics { contentDescription = "Half a hertz lower" }) { Text("−", fontSize = 24.sp) }
            Text(hz(now), fontSize = 32.sp, color = MaterialTheme.colorScheme.onSurface)
            TextButton({ onA4(now + 0.5) }, Modifier.semantics { contentDescription = "Half a hertz higher" }) { Text("+", fontSize = 24.sp) }
        }
        Slider(now.toFloat(), { onA4((it * 2).roundToInt() / 2.0) }, Modifier.semantics { contentDescription = "Pitch of A4" }, valueRange = AppModel.A4_LOW.toFloat()..AppModel.A4_HIGH.toFloat(),
            colors = SliderDefaults.colors(activeTrackColor = InTune, inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((v, what) in listOf(440.0 to "usual", 442.0 to "orchestra", 443.0 to "", 432.0 to "", 415.0 to "baroque")) FilterChip(v == now, { onA4(v) }, { Text("${v.toInt()}" + if (what.isEmpty()) "" else " $what") }) }
    }
})
