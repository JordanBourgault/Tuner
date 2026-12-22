package tuner.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tuner.KEYS
import tuner.Tuning
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

internal val InTune = Color(0xFF7FD1A0)
internal val Off = Color(0xFFF0B45B)
/** Within this many cents a string counts as in tune. */
const val TOLERANCE_CENTS = 1.5

@Composable
fun TunerTheme(content: @Composable () -> Unit) = MaterialTheme(
    darkColorScheme(
        background = Color(0xFF14171C), surface = Color(0xFF14171C), onBackground = Color(0xFFF2EDE4), onSurface = Color(0xFFF2EDE4),
        onSurfaceVariant = Color(0xFFB3B0A8), primary = Color(0xFFF2EDE4), onPrimary = Color(0xFF14171C), outline = Color(0xFF5B5F66), outlineVariant = Color(0xFF3A3F47),
        secondaryContainer = Color(0xFF2C4A3C), onSecondaryContainer = Color(0xFFDDF3E6), surfaceVariant = Color(0xFF262B33),
        surfaceContainer = Color(0xFF20252C), surfaceContainerHigh = Color(0xFF242A32), surfaceContainerHighest = Color(0xFF2F353E), surfaceContainerLow = Color(0xFF1A1E24),
    ),
    content = { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content) },
)

private val names = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
fun noteName(midi: Int) = names[midi % 12] + (midi / 12 - 1)

/** What to do, in words. */
fun advice(t: Tuning): String = when {
    t.midi == null -> "Play a note"
    t.cents == null -> "Play ${noteName(t.midi!!)}"
    abs(t.cents!!) <= TOLERANCE_CENTS -> if (t.steady) "In tune" else "In tune, settling"
    t.cents!! < 0 -> "Flat: tighten"
    else -> "Sharp: loosen"
}
fun centsText(t: Tuning): String = t.cents?.let {
    if (t.fine) String.format(Locale.US, "%+.1f", it).let { s -> if (s == "-0.0") "+0.0" else s }.replace('-', '−')
    else "≈ " + String.format(Locale.US, "%+d", it.roundToInt()).replace('-', '−')
} ?: "–"

@Composable
fun FreeTuningScreen(state: AppState, onA4: (Double) -> Unit, onLock: () -> Unit, onStep: (Int) -> Unit, onRetry: () -> Unit, onChoose: () -> Unit = {}, onTone: () -> Unit = {}) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1.2f).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) { Reading(state.tuning, onChoose) }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Controls(state, onA4, onLock, onStep, onRetry, onTone) }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Text(state.piano?.name ?: "Free tuning", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Reading(state.tuning, onChoose) }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { Controls(state, onA4, onLock, onStep, onRetry, onTone) }
        }
    }
}

@Composable
private fun Reading(t: Tuning, onChoose: () -> Unit) {
    val cents = t.cents
    val colour = when { cents == null -> MaterialTheme.colorScheme.onSurfaceVariant; abs(cents) <= TOLERANCE_CENTS -> InTune; else -> Off }
    // once the string is silent the last reading stays, dimmed
    Column(Modifier.glow(t.sounding && cents != null && abs(cents) <= TOLERANCE_CENTS).alpha(if (t.sounding || cents == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(t.midi?.let(::noteName) ?: "–", Modifier.clickable(onClickLabel = "Choose a note", onClick = onChoose), fontSize = 112.sp, lineHeight = 120.sp, fontWeight = FontWeight.Light)
        Meter(cents, colour, height = 96.dp)
        Spacer(Modifier.height(12.dp))
        Text(centsText(t) + if (cents != null) " cents" else "", fontSize = 44.sp, color = colour)
        Text(advice(t), style = MaterialTheme.typography.headlineSmall, color = colour)
        Text(when { cents == null || !t.sounding -> ""; t.steady -> "Steady reading"; t.fine -> "Moving"; else -> "Rough reading" },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** ±50 cents, stretched around the middle: there a cent matters, at the ends it does not. */
private fun stretched(cents: Double): Float = (sign(cents) * sqrt(abs(cents).coerceAtMost(50.0) / 50.0)).toFloat()

/** [calm]: even steps, for strings that waver by a few cents of themselves. */
@Composable
internal fun Meter(cents: Double?, colour: Color, tolerance: Double = TOLERANCE_CENTS, eitherSide: Boolean = false, trail: List<Double> = emptyList(), height: Dp = 72.dp, calm: Boolean = false) {
    fun place(cents: Double) = if (calm) (cents.coerceIn(-50.0, 50.0) / 50).toFloat() else stretched(cents)
    val at by animateFloatAsState(place(cents ?: 0.0), spring(stiffness = if (calm) 90f else 300f), label = "needle")
    val line = MaterialTheme.colorScheme.outline
    val said = if (cents == null) "No reading" else if (eitherSide) "${cents.roundToInt()} cents apart, side unknown" else "${cents.roundToInt()} cents"
    Canvas(Modifier.widthIn(max = 480.dp).fillMaxWidth().height(height).semantics { contentDescription = said }) {
        val mid = size.width / 2; val half = mid - 8.dp.toPx(); val y = size.height / 2; val u = size.height / 72
        val band = place(tolerance) * half
        drawRoundRect(InTune.copy(alpha = 0.22f), Offset(mid - band, y - 24 * u), Size(2 * band, 48 * u), CornerRadius(6 * u))
        drawLine(line, Offset(mid - half, y), Offset(mid + half, y), 2.dp.toPx())
        for (c in if (calm) listOf(-50, -25, 0, 25, 50) else listOf(-50, -20, -10, -5, 0, 5, 10, 20, 50)) { val x = mid + place(c.toDouble()) * half; val h = (if (c == 0) 24 else 8) * u; drawLine(line, Offset(x, y - h), Offset(x, y + h), 2.dp.toPx()) }
        trail.forEachIndexed { n, c -> drawCircle(colour.copy(alpha = 0.25f + 0.2f * (n + 3 - trail.size)), 5.dp.toPx(), Offset(mid + place(c) * half, y)) }
        // how far is known, which way is not: a pale needle on both sides
        if (cents != null && eitherSide) for (x in listOf(mid - at * half, mid + at * half)) drawLine(colour.copy(alpha = 0.45f), Offset(x, y - 30 * u), Offset(x, y + 30 * u), 6.dp.toPx(), StrokeCap.Round)
        else if (cents != null) drawLine(colour, Offset(mid + at * half, y - 30 * u), Offset(mid + at * half, y + 30 * u), 6.dp.toPx(), StrokeCap.Round)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(state: AppState, onA4: (Double) -> Unit, onLock: () -> Unit, onStep: (Int) -> Unit, onRetry: () -> Unit, onTone: () -> Unit) {
    val t = state.tuning
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ onStep(-1) }, Modifier.heightIn(min = 56.dp), t.midi != KEYS.first, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(t.midi?.let { if (it == KEYS.first) "‹" else "‹ " + noteName(it - 1) } ?: "Lower", maxLines = 1, softWrap = false) }
        Button(onLock, Modifier.heightIn(min = 56.dp), enabled = t.midi != null, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(if (t.locked) "Follow what I play" else if (t.midi != null) "Stay on ${noteName(t.midi!!)}" else "Stay on it", maxLines = 1, softWrap = false) }
        OutlinedButton({ onStep(1) }, Modifier.heightIn(min = 56.dp), t.midi != KEYS.last, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(t.midi?.let { if (it == KEYS.last) "›" else noteName(it + 1) + " ›" } ?: "Higher", maxLines = 1, softWrap = false) }
    }
    val playing = state.tone != null
    FilledTonalButton(onTone, Modifier.heightIn(min = 48.dp), enabled = t.midi != null) { Text(if (playing) "Stop the note" else if (t.midi != null) "Hear ${noteName(t.midi!!)}" else "Hear the note") }
    if (playing) Text(if (state.volumeOff) "The phone's media volume is off. Turn it up." else "The tuner waits while the phone plays.", style = MaterialTheme.typography.bodySmall, color = if (state.volumeOff) Off else MaterialTheme.colorScheme.onSurfaceVariant)
    if (state.piano == null) PitchOfA(state.a4Hz, onA4) else Text("A4 = ${hz(state.a4Hz)}", style = MaterialTheme.typography.titleMedium)
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    when (state.microphone) {
        MicrophoneState.FAILED -> NoMicrophone(onRetry)
        else -> Text(
            (if (state.curve != null) "Tuning to this piano's own curve." else "No piano loaded. On a well-tuned piano the low notes read a little flat here and the high notes a little sharp.") +
                if (state.microphone == MicrophoneState.PROCESSED) " This phone filters its microphone, so readings may be less exact." else "",
            style = MaterialTheme.typography.bodySmall, color = quiet, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
    }
}

@Composable
internal fun NoMicrophone(onRetry: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text("The microphone is not available.", color = Off); TextButton(onRetry) { Text("Try again") }
}

@Composable
fun MicrophoneNeeded(refused: Boolean, onAsk: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(32.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text("The tuner listens to your instrument", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(if (refused) "Without the microphone it can't hear a note." else "Sound is measured on the phone and never saved or sent.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Button(onAsk, Modifier.heightIn(min = 56.dp)) { Text("Allow microphone") }
    }
}
