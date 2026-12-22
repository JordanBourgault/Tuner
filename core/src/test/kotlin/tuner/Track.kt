package tuner

import java.io.File

/** Everything shown, live and by today's code, as a table for analysis: ./gradlew :core:track -Ptake=... */
fun main(args: Array<String>) {
    val take = Take(File(args[0]))
    fun row(v: StringView?) = v?.run { listOf(if (tuning.sounding && tuning.cents != null) 1 else 0, "%.2f".format(tuning.cents ?: 0.0), tuning.strikes, unison?.let { "%.2f".format(it.apart * (if (it.side < 0) -1 else 1)) } ?: "-", unison?.side ?: 0, phase, hint ?: "-", if (unison?.together == true) 1 else 0).joinToString("\t") } ?: "0\t0\t0\t-\t0\t-\t-\t0"
    for (p in take.parts.filter { it.listening.what == "instrument" }) {
        var i = 0; var live: StringView? = null
        for ((at, v) in take.replay(p)) { while (i < p.shown.size && p.shown[i].at <= at) live = p.shown[i++].tuning?.let { StringView(it) }; println("${live?.tuning?.midi ?: 0}\t${v.tuning.midi ?: 0}\t${"%.3f".format(at / 48000.0)}\t${row(live)}\t${row(v)}") }
    }
    val own = HashMap<Int, Double?>()
    for (p in take.parts.filter { it.listening.what == "string" }) {
        var t: StringTuner? = null; var i = 0; var live: StringView? = null
        for ((at, v) in take.replay(p, p.listening.ownBeat ?: own[p.listening.midi]) { t = it }) { while (i < p.shown.size && p.shown[i].at <= at) live = p.shown[i++].string; println("${p.listening.step!!.midi}\t${p.listening.step!!.string}\t${"%.3f".format(at / 48000.0)}\t${row(live)}\t${row(v)}\t${if (v.unison?.another == true) 1 else 0}") }
        if (p.listening.step!!.string == 1) { own[p.listening.midi!!] = t?.ownBeat; System.err.println("own beat of ${p.listening.midi}: ${t?.ownBeat} ${t?.heardAlone}") }
    }
}
