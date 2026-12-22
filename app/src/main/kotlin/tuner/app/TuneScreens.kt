package tuner.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tuner.*
import tuner.StringTuner.Hint
import tuner.StringTuner.Phase
import kotlin.math.abs

@Composable
fun TuneIntroScreen(p: Piano, onBegin: () -> Unit) = Page("Tune ${p.name}", { BigButton("Begin", onClick = onBegin) }) {
    PitchVerdict.of(p.pitchCheck, p.a4Hz)?.takeIf { it.advice != PitchVerdict.Advice.READY }?.let {
        Text(verdictText(it), color = Off)
        Text("The app cannot guide a rough pass yet. A fine tuning now will slip, most of all on the first keys.", color = Off)
    }
    Text("You need a tuning lever and one rubber wedge mute.", style = MaterialTheme.typography.titleMedium)
    Text("You go up from ${noteName(p.layout.lastDouble + 1)} to the top, then down through the bass. On each key the first string is tuned to the app and the others to that one, by ear.")
    Text("Move the lever slowly and a very little at a time. Before you turn, check it sits on the pin of the string you hear: turning the wrong pin is how strings break.")
    Quiet("Every string is saved as you go. Stop whenever you like and go on another day.")
}

fun stringName(s: PlanStep) = when {
    s.strings == 1 -> "only string"
    s.string == 1 -> "left string"
    s.string == s.strings -> "right string"
    else -> "centre string"
}

fun wedgeText(s: PlanStep, alone: Boolean): String = if (alone) "Mute the key's other strings, so that only the ${stringName(s)} sounds." else when (s.wedge) {
    Wedge.BETWEEN_CENTRE_AND_RIGHT -> "Wedge between the centre and right strings. Only the left one sounds."
    Wedge.RIGHT_OF_KEY -> if (s.string == 1) "Wedge to the right of this key's strings, against the right one. Only the left one sounds." else "Wedge to the right of this key's strings, against the right one. Left and centre sound."
    Wedge.NONE -> if (s.strings == 1) "One string, no wedge." else "Take the wedge out. All its strings sound."
}

/** The one thing to do now. */
fun instruction(s: PlanStep, v: StringView, alone: Boolean): String = when {
    v.hint == Hint.NOT_HEARD -> "I can't hear ${noteName(s.midi)}. Check the key and the wedge."
    s.byEar && !alone -> matching(s, v)
    v.hint == Hint.TOO_SHARP -> "Too sharp. Stop, and loosen."
    v.hint == Hint.STUCK -> "The pitch is not moving. Stop, and check the lever is on the right pin."
    v.phase == Phase.READY -> "In tune, and it holds."
    v.phase == Phase.BLOWS && v.blows < StringTuner.BLOWS -> "In tune. Now strike it firmly twice to settle the string."
    v.phase == Phase.BLOWS -> "Play once more and let it ring."
    v.tuning.cents == null -> "Play ${noteName(s.midi)}."
    abs(v.tuning.cents!!) <= StringTuner.tolerance(s.midi) -> "Nearly there. Let it ring."
    v.hint == Hint.MOVED -> if (v.tuning.cents!! < 0) "It slipped. Tighten a little." else "It slipped. Loosen a little."
    v.tuning.cents!! < 0 -> "Flat. Tighten."
    else -> "Sharp. Loosen."
}

/** Which way to turn a string that is matched to the others. */
private fun matching(s: PlanStep, v: StringView): String {
    val u = v.unison; val name = stringName(s)
    return when {
        u == null -> "Play ${noteName(s.midi)} and let it ring. Turn the $name until the beating slows down and stops."
        u.another && s.string < s.strings -> "I hear another string too. Check that the wedge mutes the string to the right."
        u.another -> "I hear one pitch too many. An earlier string may have slipped: go back and check it."
        u.together && v.beating != true -> "I hear one pitch. Strike firmly a few times, then let your ear decide."
        u.side == 0 && u.apart < CLOSE_CENTS -> "Very close. Turn the $name a hair. If the beating speeds up, go back."
        u.side == 0 -> "I can't tell which way yet. Play again and let it ring."
        else -> "The $name is ${if (u.side < 0) "flat. Tighten" else "sharp. Loosen"}${if (u.apart < CLOSE_CENTS) " a hair." else "."}"
    }
}
private const val CLOSE_CENTS = 3.0

/** The middle is the first string of the key, the needle the one being turned. */
@Composable
private fun UnisonMeter(v: StringView) {
    val u = v.unison?.takeIf { !it.another }; val one = u != null && u.together && v.beating != true
    val colour = if (u == null) MaterialTheme.colorScheme.onSurfaceVariant else if (one) InTune else Off
    Column(Modifier.fillMaxWidth().alpha(if (v.tuning.sounding && !v.unisonOld || u == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 480.dp).fillMaxWidth(), Arrangement.SpaceBetween) { Quiet("flat"); Quiet("left string"); Quiet("sharp") }
        Meter(u?.let { if (one) 0.0 else if (it.side == 0) it.apart else it.side * it.apart }, colour, Unison.TOGETHER_CENTS, u != null && !one && u.side == 0, v.trail)
        Text(if (u == null) "–" else if (one) "together" else "%.1f cents apart".format(u.apart), fontSize = 28.sp, color = colour)
    }
}

@Composable
fun TuneScreen(state: AppState, onDone: (Outcome) -> Unit, onBack: () -> Unit, onJump: (Int) -> Unit, onAlone: (Boolean) -> Unit, onRetry: () -> Unit) {
    val p = state.piano!!; val s = state.step ?: return; val v = state.string; val run = p.run ?: return
    val plan = remember(p.layout) { tuningPlan(p.layout) }
    val done = remember(run, plan) { run.keysDone(plan) }
    val byEar = s.byEar && !state.alone
    var choosing by remember { mutableStateOf(false) }
    val warn = v.hint == Hint.STUCK || v.hint == Hint.TOO_SHARP || v.hint == Hint.NOT_HEARD
    Page("", {
        if (byEar) BigButton("They sound as one") { onDone(Outcome.BY_EAR) }
        else BigButton("Next", v.phase == Phase.READY) { onDone(Outcome.TUNED) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Small("Back", plan.first() != s, onBack)
            if (s.byEar) Small(if (state.alone) "By ear" else "Check alone") { onAlone(!state.alone) }
            else Small("Good enough", v.tuning.cents != null && v.phase != Phase.READY) { onDone(Outcome.ACCEPTED) }
            Small("Skip") { onDone(Outcome.SKIPPED) }
            Small("Keys") { choosing = true }
        }
    }) {
        LinearProgressIndicator({ done.size / 88f }, Modifier.fillMaxWidth().semantics { contentDescription = "${done.size} of 88 keys tuned" })
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column { Text(noteName(s.midi), fontSize = 72.sp, lineHeight = 76.sp, fontWeight = FontWeight.Light); Text(stringName(s), style = MaterialTheme.typography.titleLarge) }
            WedgePicture(s, state.alone)
        }
        Text(wedgeText(s, state.alone))
        val c = v.tuning.cents
        if (byEar) UnisonMeter(v) else Column(Modifier.fillMaxWidth().alpha(if (v.tuning.sounding || c == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
            val colour = if (c == null) MaterialTheme.colorScheme.onSurfaceVariant else if (abs(c) <= StringTuner.tolerance(s.midi)) InTune else Off
            Meter(c, colour, StringTuner.tolerance(s.midi)); Text(centsText(v.tuning) + if (c != null) " cents" else "", fontSize = 28.sp, color = colour)
        }
        Text(instruction(s, v, state.alone), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge, color = if (warn) Off else if (v.phase != Phase.TUNE && !byEar) InTune else MaterialTheme.colorScheme.onSurface)
        if (!byEar && v.phase == Phase.BLOWS) Quiet("Firm strikes: ${minOf(v.blows, StringTuner.BLOWS)} of ${StringTuner.BLOWS}")
        if (byEar && run.results.any { it.midi == s.midi && it.string == 1 && it.ownBeat != null }) Quiet("The left string beats a little by itself, so this key will never be perfectly still. Aim for the calmest sound.")
        if (byEar) Quiet(when {
            v.unison?.another == true -> "Until it is silent I can't say which way to turn. Check the lever is on the right pin, too."
            v.unison?.together == true && v.beating != true -> "Slower beating than I can hear is still possible."
            v.unison?.side == 0 -> "Let it ring as long as it will."
            v.unison != null -> "If the beating speeds up as you turn, go the other way: trust your ear over the needle."
            v.beating == true -> "The app hears beating."
            else -> "The needle shows this string against the left one. Dots are the strikes before."
        })
        if (s.midi >= 84 && !byEar) Quiet("Strings this short ring only briefly. Play the octave below with it and trust your ear if it disagrees.")
        if (state.microphone == MicrophoneState.FAILED) NoMicrophone(onRetry)
    }
    if (choosing) KeyChooser(done, run.skipped(plan).map { it.midi }.toSet(), s.midi, { choosing = false }) { choosing = false; onJump(it) }
}

@Composable
private fun Small(text: String, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(text, maxLines = 1, softWrap = false) }

/** This key's strings between its neighbours', seen from the keyboard, with the wedge where it goes. */
@Composable
private fun WedgePicture(s: PlanStep, alone: Boolean) {
    val quiet = MaterialTheme.colorScheme.outline; val rubber = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.size(150.dp, 104.dp).semantics { contentDescription = wedgeText(s, alone) }) {
        val gap = 14.dp.toPx(); val width = gap * (s.strings - 1); val left = (size.width - width) / 2
        fun line(x: Float, on: Boolean, now: Boolean) = drawLine(if (now) InTune else if (on) rubber else quiet, Offset(x, 0f), Offset(x, size.height), (if (now) 5.dp else if (on) 3.dp else 1.5.dp).toPx(), StrokeCap.Round)
        for (side in listOf(left - gap * 2.4f, left + width + gap * 2.4f)) line(side, false, false)
        for (n in 1..s.strings) line(left + gap * (n - 1), if (alone) n == s.string else n <= s.string, n == s.string)
        fun wedge(from: Float, to: Float) { val y = size.height * 0.3f; drawPath(Path().apply { moveTo(from, y); lineTo(to, y); lineTo((from + to) / 2, y + 44.dp.toPx()); close() }, rubber) }
        if (!alone) when (s.wedge) {
            Wedge.BETWEEN_CENTRE_AND_RIGHT -> wedge(left + gap, left + 2 * gap)
            Wedge.RIGHT_OF_KEY -> wedge(left + width, left + width + gap * 2.4f)
            Wedge.NONE -> {}
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyChooser(done: Set<Int>, skipped: Set<Int>, now: Int, onClose: () -> Unit, onKey: (Int) -> Unit) = AlertDialog(onClose, { TextButton(onClose) { Text("Close") } }, title = { Text("Go to a key") }, text = {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        Quiet("✓ tuned, – skipped. Tuning a key's first string again means matching its others again.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { for (m in KEYS) FilterChip(m == now, { onKey(m) }, { Text(noteName(m) + if (m in done) " ✓" else if (m in skipped) " –" else "") }) }
    }
})

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TuneEndScreen(p: Piano, onJump: (Int) -> Unit, onEnd: () -> Unit, onHome: () -> Unit) {
    val run = p.run ?: return
    val plan = tuningPlan(p.layout); val skipped = run.skipped(plan).map { it.midi }.distinct(); val done = run.keysDone(plan).size
    Page(if (skipped.isEmpty()) "Every key is tuned" else "$done of 88 keys tuned", { BigButton("Finish this tuning", onClick = onEnd); TextButton(onHome) { Text("Later") } }) {
        if (skipped.isNotEmpty()) {
            Text("You skipped these. Tap one to go back to it.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in skipped) AssistChip({ onJump(m) }, { Text(noteName(m)) }) }
        }
        val first = plan.first().midi
        Text("Now check the first keys again. They have had the longest time to slip.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in listOf(first, first + 4, first + 7, first + 12)) AssistChip({ onJump(m) }, { Text(noteName(m)) }) }
        Quiet("Then play something you know well.")
    }
}
