package tuner

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlin.math.abs
import kotlin.math.log2

@Serializable enum class PianoType { GRAND, UPRIGHT }

/** Which keys have one, two or three strings. */
@Serializable
data class StringLayout(val lastSingle: Int = 28, val lastDouble: Int = 40) {
    fun strings(midi: Int) = if (midi <= lastSingle) 1 else if (midi <= lastDouble) 2 else 3
}

/** One string as measured: its pitch when found, and its stiffness (the inharmonicity B). */
@Serializable data class Sample(val midi: Int, val f1Hz: Double, val stiffness: Double, val takenAtMs: Long)

/** A key's pitch as found, cents from where a piano like this has it; null when it was skipped. */
@Serializable data class Heard(val midi: Int, val cents: Double?)

/** Found further off than this, a string's stiffness is worked out anew for its proper pitch. */
private const val FAR_CENTS = 50.0

@Serializable
data class Piano(
    val id: String,
    val name: String,
    val type: PianoType = PianoType.GRAND,
    val a4Hz: Double = 440.0,
    val layout: StringLayout = StringLayout(),
    val pitchCheck: List<Heard> = emptyList(),
    val samples: List<Sample> = emptyList(),
    val createdAtMs: Long = 0,
    /** Every tuning, the latest last. */
    val runs: List<TuningRun> = emptyList(),
    /** The shape of this file, for later versions of the app. */
    val format: Int = 1,
) {
    val missing: List<Int> get() = Curve.SAMPLED.filter { k -> samples.none { it.midi == k } }
    val learned: Boolean get() = missing.isEmpty()

    /** Worked out afresh from the measurements, never stored. Null until all are in. */
    fun curve(): Curve? = if (learned) Curve(a4Hz, Curve.typical(a4Hz).let { usual -> samples.associate { it.midi to it.atPitch(usual) } }) else null
    /** What a rough pass goes by: an ordinary piano's curve will do for that. */
    fun roughCurve(): Curve = curve() ?: Curve.typical(a4Hz)
    val plan: List<PlanStep> get() = tuningPlan(layout, run?.pass ?: Pass.FINE)
    /** A string far off pitch when measured is stiffer, or less stiff, than it will be once tuned: stiffness counts against tension, and that goes with the pitch squared. */
    private fun Sample.atPitch(usual: Curve): Double {
        val off = f1Hz / usual.f1(midi)
        return if (abs(1200 * log2(off)) in FAR_CENTS..400.0) stiffness * off * off else stiffness
    }
    /** The tuning under way, if any. */
    val run: TuningRun? get() = runs.lastOrNull()?.takeIf { it.endedAtMs == null }
    /** With [r] in place of the tuning under way, or as a new one. */
    fun with(r: TuningRun) = copy(runs = (if (run != null) runs.dropLast(1) else runs) + r)
    fun with(s: Sample) = copy(samples = (samples.filter { it.midi != s.midi } + s).sortedBy { it.midi })
}

/** One readable file per piano in [folder]. */
class PianoStore(private val folder: File) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    /** The pianos that can be read, newest first. A damaged file is left where it is, not deleted. */
    fun all(): List<Piano> = folder.listFiles { f -> f.name.endsWith(END) }.orEmpty()
        .mapNotNull { runCatching { json.decodeFromString<Piano>(it.readText()) }.getOrNull() }
        .sortedByDescending { it.createdAtMs }

    /** Written beside the old file and then put in its place, so an interrupted save loses nothing. */
    fun save(p: Piano) {
        folder.mkdirs()
        val fresh = File(folder, p.id + ".new")
        fresh.writeText(json.encodeToString(p))
        Files.move(fresh.toPath(), file(p.id).toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
    }

    fun delete(id: String) { file(id).delete() }

    private fun file(id: String): File { require(id.matches(Regex("[A-Za-z0-9-]+"))); return File(folder, id + END) }
    private companion object { const val END = ".json" }
}
