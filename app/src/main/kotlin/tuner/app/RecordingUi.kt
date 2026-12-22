package tuner.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private val Red = Color(0xFFE5534B)

/** Over every screen while recording: that it is on, and two ways to say "look here". */
@Composable
fun RecordingBand(r: Recording, onMark: (String) -> Unit) = Row(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).statusBarsPadding().padding(horizontal = 16.dp, vertical = 4.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    if (r.failure != null) { Text("Recording stopped: ${r.failure}", color = Red); return@Row }
    Box(Modifier.size(10.dp).background(Red, CircleShape).semantics { contentDescription = "Recording" })
    Text("%d:%02d".format(r.seconds / 60, r.seconds % 60) + if (r.marks > 0) "  ${r.marks} marked" else "", Modifier.weight(1f), maxLines = 1)
    for (what in listOf("Not heard", "Wrong")) FilledTonalButton({ onMark(what) }, contentPadding = PaddingValues(horizontal = 12.dp)) { Text(what, maxLines = 1, softWrap = false) }
}

@Composable
fun RecordingCard(on: Boolean, takes: Takes, onRecord: (Boolean) -> Unit, onDelete: () -> Unit) {
    var deleting by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("Debug recording", style = MaterialTheme.typography.titleMedium)
                Switch(on, onRecord, Modifier.semantics { contentDescription = "Debug recording" })
            }
            Quiet("Keeps the sound and what the app shows whenever it listens, voices included. It stays on this phone. About 12 MB a minute.")
            if (takes.count > 0 && !on) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text("${takes.count} recorded, ${takes.bytes / 1_000_000} MB"); TextButton({ deleting = true }) { Text("Delete all") }
            }
        }
    }
    if (deleting) Ask("Delete all debug recordings?", "They are gone for good, unless you copied them.", "Delete", { deleting = false }) { deleting = false; onDelete() }
}
