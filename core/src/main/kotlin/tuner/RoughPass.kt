package tuner

import kotlinx.serialization.Serializable

/** ROUGH: every string brought near its pitch, quickly. FINE: every string to its exact place. */
@Serializable enum class Pass { ROUGH, FINE }

/**
 * How far past its place a string is pulled in a rough pass. Every string tightened later presses the soundboard down
 * and lets those before it go flat again, by a share of how flat the piano was around there. So the aim is that much
 * too high. [known]: how flat this string was found, if it was read in this pass before; [nearby]: the keys around it.
 */
@Serializable
data class Raise(val share: Double, val nearby: List<Double> = emptyList(), val known: Double? = null) {
    /** The aim in cents from the string's place, once it has been [found] that far off. The middle value: one odd string must not decide. */
    fun aim(found: Double?): Double {
        val all = (nearby + listOfNotNull(known ?: found)).sorted()
        if (all.isEmpty()) return 0.0
        val flat = (all[all.size / 2] + all[(all.size - 1) / 2]) / 2
        // that far down it takes a second pass whatever is done now, so old strings are not pulled past their place yet
        return if (flat < TWO_PASSES) 0.0 else (-share * flat).coerceIn(-MOST_BELOW, MOST_ABOVE)
    }

    companion object {
        /** Never further above, whatever was found: this is where strings break. */
        const val MOST_ABOVE = 30.0
        const val MOST_BELOW = 10.0
        const val TWO_PASSES = -100.0
        const val TOLERANCE = 5.0
        /** Copper-wound bass strings give way least, and break most easily. */
        fun share(midi: Int, layout: StringLayout) = if (midi <= layout.lastDouble) 0.10 else if (midi < 72) 0.25 else 0.30
    }
}

/** What to aim for at [midi]: from what the keys just below were found at, or the pitch check while there are none. */
fun Piano.raise(midi: Int): Raise {
    val found = run?.results.orEmpty().filter { it.string == 1 && it.found != null }.associate { it.midi to it.found!! }
    val nearby = (midi - 1 downTo midi - 6).mapNotNull { found[it] }.take(4)
    val heard = pitchCheck.filter { it.cents != null }.sortedBy { kotlin.math.abs(it.midi - midi) }.take(2).map { it.cents!! }
    return Raise(Raise.share(midi, layout), nearby.ifEmpty { heard }, found[midi])
}
