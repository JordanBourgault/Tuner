package tuner

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** What was listened for from here on: enough to set up the same listener again. */
@Serializable
data class Listening(
    /** "free", "string", "pitch", "sample", "instrument" or "nothing". */
    val what: String,
    val a4Hz: Double = 440.0,
    val midi: Int? = null,
    val step: PlanStep? = null,
    val byEar: Boolean = false,
    val reference: Double? = null,
    val ownBeat: Double? = null,
    val raise: Raise? = null,
    val instrument: Instrument? = null,
    val bowed: Boolean = false,
    /** False: the same tuner goes on, with another A4 or lock. */
    val fresh: Boolean = true,
)

/** One line of the log. [at] counts the samples written before it. */
@Serializable
data class TakeLine(
    val at: Long,
    val clockMs: Long? = null,
    /** What the user or the phone did. */
    val event: String? = null,
    val piano: Piano? = null,
    val listening: Listening? = null,
    /** What the screen showed, once the sound up to [at] was heard. */
    val tuning: Tuning? = null,
    val string: StringView? = null,
)

/**
 * Debug recording: everything the microphone gave, untouched, and beside it what the app made of it. Played through
 * the same code again it gives the same answers, so a change can be judged on what really happened at the piano.
 * Calls must not overlap; writing is done on a thread of its own, so that a slow disk never costs any sound.
 */
class TakeWriter(val folder: File, private val clock: () -> Long = System::currentTimeMillis) : Closeable {
    private val disk = Executors.newSingleThreadExecutor { Thread(it, "recording") }
    private val sound: BufferedOutputStream
    private val log: Writer
    var samples = 0L
        private set
    /** Why nothing more is written, or null. */
    @Volatile var failure: String? = null
        private set

    init {
        if (!folder.mkdirs() && !folder.isDirectory) throw IOException("cannot make $folder")
        sound = FileOutputStream(File(folder, SOUND)).buffered(1 shl 16); sound.write(header(0))
        log = File(folder, LOG).bufferedWriter()
    }

    fun sound(x: FloatArray) {
        if (samples / FLUSH_EVERY != (samples + x.size) / FLUSH_EVERY) later {
            if (folder.usableSpace < KEEP_FREE) throw IOException("the phone is nearly full")
            sound.flush(); log.flush()
        }
        samples += x.size
        later { sound.write(ByteBuffer.allocate(4 * x.size).order(ByteOrder.LITTLE_ENDIAN).also { b -> x.forEach(b::putFloat) }.array()) }
    }

    fun line(event: String? = null, piano: Piano? = null, listening: Listening? = null, tuning: Tuning? = null, string: StringView? = null) {
        val l = TakeLine(samples, clock().takeIf { event != null }, event, piano, listening, tuning, string)
        later { log.write(json.encodeToString(l)); log.write("\n") }
    }

    private fun later(what: () -> Unit) {
        if (disk.isShutdown) return
        disk.execute { if (failure == null) try { what() } catch (e: IOException) { failure = e.message ?: "cannot write" } }
    }

    override fun close() {
        if (disk.isShutdown) return
        val total = samples
        disk.execute {
            runCatching { log.close() }; runCatching { sound.close() }
            runCatching { RandomAccessFile(File(folder, SOUND), "rw").use { it.write(header(total)) } }
        }
        disk.shutdown(); disk.awaitTermination(3, TimeUnit.SECONDS)
    }

    companion object {
        const val SOUND = "sound.wav"
        const val LOG = "log.jsonl"
        const val RATE = 48_000
        private const val FLUSH_EVERY = RATE
        private const val KEEP_FREE = 300_000_000L
        internal val json = Json { ignoreUnknownKeys = true }

        /** Mono, 32-bit float: the quiet end of a ringing string is what this is for. */
        private fun header(samples: Long): ByteArray {
            val bytes = (samples * 4).coerceAtMost(0xFFFFFF00L).toInt()
            return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(3).putShort(1).putInt(RATE).putInt(RATE * 4).putShort(4).putShort(32).put("data".toByteArray()).putInt(bytes).array()
        }
    }
}

/** A take read back. A recording cut short, by a dead battery say, is good up to where it stops. */
class Take(folder: File) {
    val sound: FloatArray = RandomAccessFile(File(folder, TakeWriter.SOUND), "r").use { f ->
        val n = ((f.length() - 44) / 4).coerceAtLeast(0).toInt(); val b = f.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 44, 4L * n).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        FloatArray(n).also(b::get)
    }
    val lines: List<TakeLine> = File(folder, TakeWriter.LOG).readLines().mapNotNull { runCatching { TakeWriter.json.decodeFromString<TakeLine>(it) }.getOrNull() }.filter { it.at <= sound.size }

    /** One stretch of listening for one thing. */
    class Part(val listening: Listening, val curve: Curve?, val from: Int, val to: Int, val shown: List<TakeLine>, val events: List<TakeLine>)

    val parts: List<Part> = buildList {
        var curve: Curve? = null
        val starts = lines.withIndex().filter { it.value.listening?.fresh == true }
        var seen = 0
        starts.forEachIndexed { n, (i, l) ->
            lines.subList(seen, i + 1).forEach { p -> p.piano?.let { curve = if (it.run?.pass == Pass.ROUGH) it.roughCurve() else it.curve() } }; seen = i
            val end = starts.getOrNull(n + 1)
            val inside = lines.subList(i + 1, end?.index ?: lines.size)
            add(Part(l.listening!!, curve, l.at.toInt(), (end?.value?.at ?: sound.size.toLong()).toInt(), inside.filter { it.string != null || it.tuning != null }, inside.filter { it.event != null || it.listening != null }))
        }
    }

    /** What today's code makes of [part], after every piece of sound: the position in the recording and what would be shown. */
    fun replay(part: Part, ownBeat: Double? = part.listening.ownBeat, tuner: (StringTuner) -> Unit = {}): List<Pair<Int, StringView>> {
        val l = part.listening; val out = ArrayList<Pair<Int, StringView>>()
        if (l.what == "string" && part.curve != null) {
            val t = StringTuner(l.step!!.midi, part.curve, l.byEar, l.reference, ownBeat, l.raise).also(tuner)
            for (i in part.from until part.to step PIECE) { val e = minOf(i + PIECE, part.to); out += e to t.push(sound.copyOfRange(i, e)) }
        } else if (l.what == "free") {
            val t = FreeTuner().apply { a4Hz = l.a4Hz; curve = part.curve.takeIf { l.midi == ON_CURVE } }
            val changes = ArrayDeque(part.events.filter { it.listening != null })
            for (i in part.from until part.to step PIECE) {
                while (changes.isNotEmpty() && changes.first().at <= i) changes.removeFirst().listening!!.let { c -> if (t.a4Hz != c.a4Hz) t.a4Hz = c.a4Hz; t.lockedMidi = c.midi }
                val e = minOf(i + PIECE, part.to); out += e to StringView(t.push(sound.copyOfRange(i, e)))
            }
        }
        else if (l.instrument != null) {
            val t = InstrumentTuner(l.instrument).apply { a4Hz = l.a4Hz; only = l.midi; bowed = l.bowed }
            val changes = ArrayDeque(part.events.filter { it.listening != null })
            for (i in part.from until part.to step PIECE) {
                while (changes.isNotEmpty() && changes.first().at <= i) changes.removeFirst().listening!!.let { c -> t.a4Hz = c.a4Hz; t.only = c.midi; t.bowed = c.bowed }
                val e = minOf(i + PIECE, part.to); out += e to StringView(t.push(sound.copyOfRange(i, e)))
            }
        }
        return out
    }

    companion object {
        private const val PIECE = 1024
        /** In a fresh free [Listening]: the piano's curve is used. */
        const val ON_CURVE = -1
    }
}
