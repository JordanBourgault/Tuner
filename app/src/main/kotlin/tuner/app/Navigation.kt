package tuner.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tuner.KEYS

private val House = ImageVector.Builder("House", 24.dp, 24.dp, 24f, 24f).path(fill = SolidColor(Color.White)) {
    moveTo(12f, 3f); lineTo(2f, 12f); lineTo(5f, 12f); lineTo(5f, 20f); lineTo(10f, 20f); lineTo(10f, 14f); lineTo(14f, 14f); lineTo(14f, 20f); lineTo(19f, 20f); lineTo(19f, 12f); lineTo(22f, 12f); close()
}.build()

/** Over every screen but the main menu itself: the way up, to the pianos when [toPianos], and at the right what belongs to this screen. */
@Composable
fun TopBar(onUp: () -> Unit, toPianos: Boolean, right: @Composable () -> Unit = {}) = Row(
    Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(horizontal = 12.dp).heightIn(min = 52.dp),
    Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    TextButton(onUp, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) { if (toPianos) Text("‹ Piano menu", maxLines = 1) else { Icon(House, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Main menu", maxLines = 1) } }
    right()
}

enum class KeyMark(val said: String) { NONE("not tuned"), TUNED("tuned"), SKIPPED("skipped") }

/** The whole keyboard, an octave to a row: tap the key itself. [marks] null when nothing is being kept track of. */
@Composable
fun KeyChooser(title: String, now: Int?, marks: ((Int) -> KeyMark)?, onClose: () -> Unit, onKey: (Int) -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) { Text(title, style = MaterialTheme.typography.headlineSmall); TextButton(onClose) { Text("Close") } }
            // where they do not all fit, the row one is in comes into view
            val from = with(LocalDensity.current) { (82 * ((now ?: 60) / 12 - 3).coerceAtLeast(0)).dp.roundToPx() }
            Column(Modifier.widthIn(max = 520.dp).weight(1f).verticalScroll(rememberScrollState(from)).padding(vertical = 8.dp), Arrangement.spacedBy(10.dp)) {
                for (octave in 0..7) Octave(octave, now, marks, onKey)
                if (marks != null) Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(20.dp)) { Legend(WhiteTuned, "✓ tuned"); Legend(WhiteSkipped, "– skipped"); Legend(White, "to do") }
            }
        }
    }
}

private val White = Color(0xFFEDE8DE); private val Black = Color(0xFF2B3038)
private val WhiteTuned = Color(0xFF9ED9B6); private val BlackTuned = Color(0xFF2F7552)
private val WhiteSkipped = Color(0xFFF0C483); private val BlackSkipped = Color(0xFF94652A)
private val Here = Color(0xFF3E8BFF)

@Composable
private fun Legend(colour: Color, text: String) = Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(14.dp).background(colour, RoundedCornerShape(3.dp))); Spacer(Modifier.width(6.dp)); Quiet(text) }

/** C to B, and the last C at the end of the top row. */
@Composable
private fun Octave(octave: Int, now: Int?, marks: ((Int) -> KeyMark)?, onKey: (Int) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth().height(72.dp)) {
    val wide = maxWidth / 8; val c = 12 * (octave + 1)
    @Composable
    fun Key(midi: Int, modifier: Modifier, black: Boolean) {
        val mark = marks?.invoke(midi) ?: KeyMark.NONE; val shape = RoundedCornerShape(bottomStart = 6.dp, bottomEnd = 6.dp, topStart = 2.dp, topEnd = 2.dp)
        val fill = when (mark) { KeyMark.TUNED -> if (black) BlackTuned else WhiteTuned; KeyMark.SKIPPED -> if (black) BlackSkipped else WhiteSkipped; else -> if (black) Black else White }
        Box(modifier.background(fill, shape).then(if (midi == now) Modifier.border(3.dp, Here, shape) else if (black) Modifier.border(1.dp, MaterialTheme.colorScheme.background, shape) else Modifier)
            .clickable(role = Role.Button) { onKey(midi) }.semantics { contentDescription = noteName(midi) + if (marks != null) ", ${mark.said}" else ""; selected = midi == now }, Alignment.BottomCenter) {
            val ink = if (black) White else Color(0xFF14171C)
            val sign = when (mark) { KeyMark.TUNED -> "✓"; KeyMark.SKIPPED -> "–"; else -> "" }
            // the name on every C, and on the key one stands on
            val name = if (midi % 12 == 0 || midi == now && !black || midi == KEYS.first) noteName(midi) else ""
            Text(if (black) sign else name.ifEmpty { sign }, Modifier.padding(bottom = 3.dp), color = ink, fontSize = 13.sp, maxLines = 1, softWrap = false)
        }
    }
    WHITES.forEachIndexed { n, step -> if (c + step in KEYS && (step < 12 || octave == 7)) Key(c + step, Modifier.offset(wide * n).width(wide - 2.dp).fillMaxHeight(), false) }
    for ((n, step) in BLACKS) if (c + step in KEYS) Key(c + step, Modifier.offset(wide * n - wide * 0.34f).width(wide * 0.68f).height(44.dp), true)
}
private val WHITES = listOf(0, 2, 4, 5, 7, 9, 11, 12)
/** Before which white key each black one stands. */
private val BLACKS = listOf(1 to 1, 2 to 3, 4 to 6, 5 to 8, 6 to 10)
