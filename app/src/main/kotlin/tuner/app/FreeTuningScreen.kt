package tuner.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        onSurfaceVariant = Color(0xFFB3B0A8), primary = Color(0xFFF2EDE4), onPrimary = Color(0xFF14171C), outline = Color(0xFF5B5F66),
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
fun FreeTuningScreen(state: AppState, onA4: (Double) -> Unit, onLock: () -> Unit, onStep: (Int) -> Unit, onRetry: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
        if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(1.2f).fillMaxHeight(), Arrangement.Center, Alignment.CenterHorizontally) { Reading(state.tuning) }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) { Controls(state, onA4, onLock, onStep, onRetry) }
        } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            Text(state.piano?.name ?: "Free tuning", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Reading(state.tuning) }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { Controls(state, onA4, onLock, onStep, onRetry) }
        }
    }
}

@Composable
private fun Reading(t: Tuning) {
    val cents = t.cents
    val colour = when { cents == null -> MaterialTheme.colorScheme.onSurfaceVariant; abs(cents) <= TOLERANCE_CENTS -> InTune; else -> Off }
    // once the string is silent the last reading stays, dimmed
    Column(Modifier.alpha(if (t.sounding || cents == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(t.midi?.let(::noteName) ?: "–", fontSize = 112.sp, lineHeight = 120.sp, fontWeight = FontWeight.Light)
        Meter(cents, colour)
        Spacer(Modifier.height(12.dp))
        Text(centsText(t) + if (cents != null) " cents" else "", fontSize = 32.sp, color = colour)
        Text(advice(t), style = MaterialTheme.typography.titleLarge, color = colour)
        Text(when { cents == null || !t.sounding -> ""; t.steady -> "Steady reading"; t.fine -> "Moving"; else -> "Rough reading" },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** ±50 cents, stretched around the middle: there a cent matters, at the ends it does not. */
private fun place(cents: Double): Float = (sign(cents) * sqrt(abs(cents).coerceAtMost(50.0) / 50.0)).toFloat()

@Composable
internal fun Meter(cents: Double?, colour: Color, tolerance: Double = TOLERANCE_CENTS, eitherSide: Boolean = false, trail: List<Double> = emptyList()) {
    val at by animateFloatAsState(place(cents ?: 0.0), spring(stiffness = 300f), label = "needle")
    val line = MaterialTheme.colorScheme.outline
    val said = if (cents == null) "No reading" else if (eitherSide) "${cents.roundToInt()} cents apart, side unknown" else "${cents.roundToInt()} cents"
    Canvas(Modifier.widthIn(max = 480.dp).fillMaxWidth().height(72.dp).semantics { contentDescription = said }) {
        val mid = size.width / 2; val half = mid - 8.dp.toPx(); val y = size.height / 2
        val band = place(tolerance) * half
        drawRect(InTune.copy(alpha = 0.22f), Offset(mid - band, y - 24.dp.toPx()), Size(2 * band, 48.dp.toPx()))
        drawLine(line, Offset(mid - half, y), Offset(mid + half, y), 2.dp.toPx())
        for (c in listOf(-50, -20, -10, -5, 0, 5, 10, 20, 50)) { val x = mid + place(c.toDouble()) * half; val h = (if (c == 0) 24 else 8).dp.toPx(); drawLine(line, Offset(x, y - h), Offset(x, y + h), 2.dp.toPx()) }
        trail.forEachIndexed { n, c -> drawCircle(colour.copy(alpha = 0.25f + 0.2f * (n + 3 - trail.size)), 5.dp.toPx(), Offset(mid + place(c) * half, y)) }
        // how far is known, which way is not: a pale needle on both sides
        if (cents != null && eitherSide) for (x in listOf(mid - at * half, mid + at * half)) drawLine(colour.copy(alpha = 0.45f), Offset(x, y - 30.dp.toPx()), Offset(x, y + 30.dp.toPx()), 6.dp.toPx(), StrokeCap.Round)
        else if (cents != null) drawLine(colour, Offset(mid + at * half, y - 30.dp.toPx()), Offset(mid + at * half, y + 30.dp.toPx()), 6.dp.toPx(), StrokeCap.Round)
    }
}

@Composable
private fun Controls(state: AppState, onA4: (Double) -> Unit, onLock: () -> Unit, onStep: (Int) -> Unit, onRetry: () -> Unit) {
    val t = state.tuning
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton({ onStep(-1) }, Modifier.heightIn(min = 56.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Down", maxLines = 1, softWrap = false) }
        Button(onLock, Modifier.heightIn(min = 56.dp), enabled = t.midi != null, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(if (t.locked) "Release note" else "Hold note") }
        OutlinedButton({ onStep(1) }, Modifier.heightIn(min = 56.dp), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Up", maxLines = 1, softWrap = false) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state.piano == null) TextButton({ onA4(state.a4Hz - 0.5) }, Modifier.semantics { contentDescription = "Lower A4" }) { Text("−", fontSize = 24.sp) }
        Text(String.format(Locale.US, "A4 = %.1f Hz", state.a4Hz), style = MaterialTheme.typography.titleMedium)
        if (state.piano == null) TextButton({ onA4(state.a4Hz + 0.5) }, Modifier.semantics { contentDescription = "Raise A4" }) { Text("+", fontSize = 24.sp) }
    }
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
        Text("The tuner listens to your piano", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(if (refused) "Without the microphone it can't hear a note." else "Sound is measured on the phone and never saved or sent.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Button(onAsk, Modifier.heightIn(min = 56.dp)) { Text("Allow microphone") }
    }
}
