package tuner.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tuner.*
import tuner.StringTuner.Hint
import tuner.StringTuner.Phase
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun TuneIntroScreen(p: Piano, onBegin: (Boolean) -> Unit) {
  val verdict = PitchVerdict.of(p.pitchCheck, p.a4Hz)
  var rough by rememberSaveable(p.id) { mutableStateOf(!p.learned || verdict?.rough == true) }
  Page("Tune ${p.name}", { BigButton(if (rough) "Begin the rough pass" else "Begin") { onBegin(rough) } }) {
    // without measurements there is no curve to tune finely to
    if (p.learned) Row(Modifier.fillMaxWidth().toggleable(rough, role = Role.Switch) { rough = it }, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) { Text("Rough pass first", style = MaterialTheme.typography.titleMedium); Quiet("For a piano that is far out of tune") }
        Switch(rough, null)
    }
    if (rough) Text("Every string is brought near its pitch, within 5 cents, without fuss. Most are pulled a little too high on purpose, because they sink as the rest are tightened. The fine tuning comes after.")
    else if (verdict?.rough == true) Text((if (verdict.advice == PitchVerdict.Advice.READY) "The keys stand far apart from each other. " else "Your piano is about ${abs(verdict.average).roundToInt()} cents ${if (verdict.average < 0) "flat" else "sharp"}. ") + "A fine tuning now will slip, most of all on the first keys.", color = Off)
    Text("You need a tuning lever and one rubber wedge mute.", style = MaterialTheme.typography.titleMedium)
    Text((if (rough) "You go from the lowest key to the highest." else "You go up from ${noteName(p.layout.lastDouble + 1)} to the top, then down through the bass.") + " On each key the first string is tuned to the app and the others to that one, by ear.")
    Text("Move the lever slowly and a very little at a time. Before you turn, check it sits on the pin of the string you hear: turning the wrong pin is how strings break.")
    Quiet("Every string is saved as you go. Stop whenever you like and go on another day.")
  }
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
fun instruction(s: PlanStep, v: StringView, alone: Boolean, rough: Boolean = false): String = when {
    v.hint == Hint.NOT_HEARD -> "I can't hear ${noteName(s.midi)}. Check the key and the wedge."
    s.byEar && !alone -> matching(s, v, rough)
    v.hint == Hint.ODD_KEY -> "This is far from the keys beside it. Check that you play ${noteName(s.midi)}, and that the lever is on its pin."
    v.hint == Hint.TOO_SHARP -> "Too sharp. Stop, and loosen."
    v.hint == Hint.STUCK -> "The pitch is not moving. Stop, and check the lever is on the right pin."
    v.phase == Phase.READY && rough -> "Near enough. On to the next."
    v.phase == Phase.READY -> "In tune, and it holds."
    v.phase == Phase.BLOWS && v.blows < StringTuner.BLOWS -> "In tune. Now strike it firmly twice to settle the string."
    v.phase == Phase.BLOWS -> "Play once more and let it ring."
    v.tuning.cents == null -> "Play ${noteName(s.midi)}."
    abs(v.tuning.cents!!) <= StringTuner.tolerance(s.midi, rough) -> "Nearly there. Let it ring."
    v.hint == Hint.MOVED -> if (v.tuning.cents!! < 0) "It slipped. Tighten a little." else "It slipped. Loosen a little."
    v.tuning.cents!! < 0 -> "Flat. Tighten."
    else -> "Sharp. Loosen."
}

/** Which way to turn a string that is matched to the others. */
private fun matching(s: PlanStep, v: StringView, rough: Boolean): String {
    val u = v.unison; val name = stringName(s)
    return when {
        u == null -> "Play ${noteName(s.midi)} and let it ring. Turn the $name until the beating slows down and stops."
        u.another && s.string < s.strings -> "I hear another string too. Check that the wedge mutes the string to the right."
        u.another -> "I hear one pitch too many. An earlier string may have slipped: go back and check it."
        rough && u.apart < Raise.TOLERANCE -> "Near enough for now. On to the next."
        u.together && v.beating != true -> "I hear one pitch. Strike firmly a few times, then let your ear decide."
        u.side == 0 && u.apart < CLOSE_CENTS -> "Very close. Turn the $name a hair. If the beating speeds up, go back."
        u.side == 0 -> "I can't tell which way yet. Play again and let it ring."
        else -> "The $name is ${if (u.side < 0) "flat. Tighten" else "sharp. Loosen"}${if (u.apart < CLOSE_CENTS) " a hair." else "."}"
    }
}
private const val CLOSE_CENTS = 3.0

/** The middle is the first string of the key, the needle the one being turned. */
@Composable
private fun UnisonMeter(v: StringView, rough: Boolean, tall: Boolean) {
    val u = v.unison?.takeIf { !it.another }; val one = u != null && if (rough) u.apart < Raise.TOLERANCE else u.together && v.beating != true
    val colour = if (u == null) MaterialTheme.colorScheme.onSurfaceVariant else if (one) InTune else Off
    Column(Modifier.fillMaxWidth().alpha(if (v.tuning.sounding && !v.unisonOld || u == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 480.dp).fillMaxWidth(), Arrangement.SpaceBetween) { Quiet("flat"); Quiet("left string"); Quiet("sharp") }
        Meter(u?.let { if (one && !rough) 0.0 else if (it.side == 0) it.apart else it.side * it.apart }, colour, if (rough) Raise.TOLERANCE else Unison.TOGETHER_CENTS, u != null && !one && u.side == 0, v.trail, if (tall) 104.dp else 72.dp)
        Text(if (u == null) "–" else if (one && !rough) "together" else "%.1f cents apart".format(u.apart), fontSize = if (tall) 36.sp else 28.sp, color = colour)
    }
}

/** Where the big button leads. */
private fun nextText(s: PlanStep, next: PlanStep?) = when { next == null || next == s -> "That was the last one"; next.midi == s.midi -> "Next: ${stringName(next)}"; else -> "Next: ${noteName(next.midi)}" }

/** On to the next string: filled when this one is done, outlined when it would be left as it is. */
@Composable
private fun Forward(text: String, next: String, enabled: Boolean = true, done: Boolean = true, onClick: () -> Unit) {
    val body: @Composable RowScope.() -> Unit = { Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(text, fontSize = 17.sp); Text(next, style = MaterialTheme.typography.bodySmall) } }
    val size = Modifier.fillMaxWidth().heightIn(min = 60.dp)
    if (done) Button(onClick, size, enabled, content = body) else OutlinedButton(onClick, size, enabled, content = body)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TuneScreen(state: AppState, onDone: (Outcome) -> Unit, onBack: () -> Unit, onChoose: () -> Unit, onAlone: (Boolean) -> Unit, onRetry: () -> Unit) {
    val p = state.piano!!; val s = state.step ?: return; val v = state.string; val run = p.run ?: return
    val rough = run.pass == Pass.ROUGH; val tolerance = StringTuner.tolerance(s.midi, rough)
    val plan = remember(p.layout, run.pass) { p.plan }
    val done = remember(run, plan) { run.keysDone(plan) }
    val byEar = s.byEar && !state.alone
    val warn = v.hint == Hint.STUCK || v.hint == Hint.TOO_SHARP || v.hint == Hint.NOT_HEARD || v.hint == Hint.ODD_KEY
    // read from the music desk, both hands on the lever: as large as the phone allows
    val tall = LocalConfiguration.current.screenHeightDp >= 700
    Page("", {
        val next = nextText(s, run.next(plan, s))
        if (byEar) Forward(if (rough) "Near enough" else "They sound as one", next) { onDone(Outcome.BY_EAR) }
        else if (v.phase == Phase.READY) Forward("Done", next) { onDone(Outcome.TUNED) }
        else Forward("Accept as it is", next, v.tuning.cents != null, false) { onDone(Outcome.ACCEPTED) }
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Small("‹ Previous string", plan.first() != s, onBack)
            if (s.byEar) Small(if (state.alone) "Match by ear" else "Check alone") { onAlone(!state.alone) }
            Small(if (s.string == 1) "Skip key ›" else "Skip string ›") { onDone(Outcome.SKIPPED) }
        }
    }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Progress(done.size / 88f, Modifier.weight(1f)); Spacer(Modifier.width(12.dp)); Text("${done.size} of 88 keys", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.clickable(onClickLabel = "Choose a key", onClick = onChoose)) { Text(noteName(s.midi), fontSize = 72.sp, lineHeight = 76.sp, fontWeight = FontWeight.Light); Text(stringName(s), style = MaterialTheme.typography.titleLarge) }
            WedgePicture(s, state.alone)
        }
        Text(wedgeText(s, state.alone))
        val c = v.tuning.cents
        if (byEar) UnisonMeter(v, rough, tall) else Column(Modifier.fillMaxWidth().glow(v.phase == Phase.READY && v.tuning.sounding).alpha(if (v.tuning.sounding || c == null) 1f else 0.55f), horizontalAlignment = Alignment.CenterHorizontally) {
            val colour = if (c == null) MaterialTheme.colorScheme.onSurfaceVariant else if (abs(c) <= tolerance) InTune else Off
            Meter(c, colour, tolerance, height = if (tall) 104.dp else 72.dp); Text(centsText(v.tuning) + if (c != null) " cents" else "", fontSize = if (tall) 40.sp else 28.sp, color = colour)
        }
        Text(instruction(s, v, state.alone, rough), Modifier.fillMaxWidth(), style = if (tall) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge, color = if (warn) Off else if (v.phase != Phase.TUNE && !byEar) InTune else MaterialTheme.colorScheme.onSurface)
        if (!byEar && v.phase == Phase.BLOWS) Quiet("Firm strikes: ${minOf(v.blows, StringTuner.BLOWS)} of ${StringTuner.BLOWS}")
        if (rough && !byEar) v.found?.let { f ->
            val aim = v.aim.roundToInt()
            Quiet("Found ${if (abs(f) < 1) "at its place" else "${abs(f).roundToInt()} cents ${if (f < 0) "flat" else "sharp"}"}. " + when {
                f < Raise.TWO_PASSES && aim == 0 -> "Go up slowly. It is not pulled past its place this time: there will be a second pass."
                aim > 0 -> "The middle of the scale is $aim cents above its place, because it will sink."
                aim < 0 -> "The middle of the scale is ${-aim} cents below its place, because it will rise."
                else -> "The middle of the scale is its place."
            })
        }
        if (!rough && byEar && run.results.any { it.midi == s.midi && it.string == 1 && it.ownBeat != null }) Quiet("The left string beats a little by itself, so this key will never be perfectly still. Aim for the calmest sound.")
        if (byEar) Quiet(when {
            v.unison?.another == true -> "Until it is silent I can't say which way to turn. Check the lever is on the right pin, too."
            rough -> "Close is enough in this pass. The fine tuning takes care of the beating."
            v.unison?.together == true && v.beating != true -> "Slower beating than I can hear is still possible."
            v.unison?.side == 0 -> "Let it ring as long as it will."
            v.unison != null -> "If the beating speeds up as you turn, go the other way: trust your ear over the needle."
            v.beating == true -> "The app hears beating."
            else -> "The needle shows this string against the left one. Dots are the strikes before."
        })
        if (s.midi >= 84 && !byEar) Quiet("Strings this short ring only briefly. Play the octave below with it and trust your ear if it disagrees.")
        if (state.microphone == MicrophoneState.FAILED) NoMicrophone(onRetry)
    }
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
fun TuneEndScreen(p: Piano, onJump: (Int) -> Unit, onEnd: () -> Unit) {
    val run = p.run ?: return
    val rough = run.pass == Pass.ROUGH; val plan = p.plan; val skipped = run.skipped(plan).map { it.midi }.distinct(); val done = run.keysDone(plan).size
    Page(if (rough) "The rough pass is done" else if (skipped.isEmpty()) "Every key is tuned" else "$done of 88 keys tuned", { BigButton(if (rough) "Check the pitch again" else "Finish this tuning", onClick = onEnd) }) {
        if (skipped.isNotEmpty()) {
            Text("You skipped these. Tap one to go back to it.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in skipped) AssistChip({ onJump(m) }, { Text(noteName(m)) }) }
        }
        if (rough) {
            Text("The strings and the frame are still giving way. Leave the piano for a day if you can, or at least play it hard for a few minutes.")
            Text("Then check the pitch again. The app tells you whether it is ready for the fine tuning or needs another rough pass.")
            return@Page
        }
        val first = plan.first().midi
        Text("Now check the first keys again. They have had the longest time to slip.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (m in listOf(first, first + 4, first + 7, first + 12)) AssistChip({ onJump(m) }, { Text(noteName(m)) }) }
        Quiet("Then play something you know well.")
    }
}
