package tuner

import at.clavierhaus.claviertuner.tuning.Notes
import java.io.File

/** What was shown at the piano beside what today's code makes of the same sound: ./gradlew :core:replay -Ptake=takes/... */
fun main(args: Array<String>) {
    val take = Take(File(args[0])); val s = { n: Number -> n.toDouble() / SR }
    println("%.0f s of sound, %d marks".format(s(take.sound.size), take.lines.count { it.event?.startsWith("mark") == true }))
    for (p in take.parts.filter { it.listening.what in listOf("string", "free", "instrument") }) {
        val l = p.listening; val byEar = l.byEar
        println("\n${l.step?.let { Notes.name(it.midi) + " string ${it.string} of ${it.strings}" + if (byEar) ", matched to ${l.reference}" else "" } ?: l.instrument?.label ?: "free"}  %.1f-%.1f s".format(s(p.from), s(p.to)))
        p.events.forEach { println("   %.1f s  %s".format(s(it.at), it.event ?: it.listening)) }
        fun useful(v: StringView?) = v != null && (if (byEar) v.unison != null && v.tuning.sounding else v.tuning.sounding && v.tuning.cents != null)
        val now = take.replay(p); var i = 0; var live: StringView? = null
        val both = now.map { (at, v) -> while (i < p.shown.size && p.shown[i].at <= at) { live = p.shown[i].string ?: StringView(p.shown[i].tuning!!); i++ }; Triple(at, live, v) }
        // from strike to strike
        both.groupBy { it.third.tuning.strikes }.forEach { (n, g) ->
            fun tell(v: List<Pair<Int, StringView?>>): String {
                val u = v.filter { useful(it.second) }; if (u.isEmpty()) return "nothing"
                val e = u.last().second!!; return "after %.2f s, for %.1f s: %s".format(s(u.first().first - g.first().first), s(u.size * 1024), if (byEar) "%+.1f%s".format(e.unison!!.apart * (if (e.unison!!.side < 0) -1 else 1), if (e.unison!!.side == 0) "?" else "") else "%+.1f %s".format(e.tuning.cents, e.phase))
            }
            var peak = 0f; for (k in g.first().first - 1024 until g.last().first) peak = maxOf(peak, kotlin.math.abs(take.sound[k.coerceAtLeast(0)]))
            println("   strike %2d  %6.1f s  long %4.1f  peak %5.1f dB | shown %s | now %s".format(n, s(g.first().first), s(g.size * 1024), 20 * kotlin.math.log10(peak + 1e-9f), tell(g.map { it.first to it.second }), tell(g.map { it.first to it.third })))
        }
    }
}
