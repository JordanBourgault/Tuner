package tuner

import kotlinx.serialization.Serializable

/** Where the one wedge goes, seen from the keyboard. */
enum class Wedge { NONE, BETWEEN_CENTRE_AND_RIGHT, RIGHT_OF_KEY }

/** One string to tune: number [string] of the key's [strings], counted from the left. */
@Serializable
data class PlanStep(val midi: Int, val string: Int, val strings: Int) {
    /** The first string of a key is tuned to the app, the others to the first, by ear. */
    val byEar get() = string > 1
    /** Lets exactly the strings sound that this step needs. */
    val wedge get() = when {
        string == strings -> Wedge.NONE
        strings == 3 && string == 1 -> Wedge.BETWEEN_CENTRE_AND_RIGHT
        else -> Wedge.RIGHT_OF_KEY
    }
}

/** Up from the first key with three strings to the top, then down through the bass; a rough pass simply from the bottom up. Targets do not depend on the order. */
fun tuningPlan(layout: StringLayout, pass: Pass = Pass.FINE): List<PlanStep> =
    (if (pass == Pass.ROUGH) KEYS.toList() else (layout.lastDouble + 1..KEYS.last) + (layout.lastDouble downTo KEYS.first))
        .flatMap { m -> val n = layout.strings(m); (1..n).map { PlanStep(m, it, n) } }

/** TUNED: the app saw it settle. BY_EAR: the user says so. ACCEPTED: left as it was, on the user's word. */
@Serializable enum class Outcome { TUNED, BY_EAR, ACCEPTED, SKIPPED }

@Serializable data class StringResult(val midi: Int, val string: Int, val outcome: Outcome, val cents: Double? = null, val atMs: Long = 0,
    /** Where the string's own second pitch lies, if it beats by itself. */
    val ownBeat: Double? = null,
    /** Rough pass: where the string stood before it was touched. */
    val found: Double? = null)

/** One tuning of the whole piano, over as many days as it takes. The latest result is last. */
@Serializable
data class TuningRun(val startedAtMs: Long, val results: List<StringResult> = emptyList(), val endedAtMs: Long? = null, val pass: Pass = Pass.FINE) {
    fun of(s: PlanStep) = results.firstOrNull { it.midi == s.midi && it.string == s.string }

    /**
     * Writes down what became of [step]. The other strings of the key hang on the first: tuned anew, they must be
     * matched to it again; skipped, there is nothing to match them to.
     */
    fun with(step: PlanStep, outcome: Outcome, cents: Double?, atMs: Long, ownBeat: Double? = null, found: Double? = null): TuningRun {
        val kept = results.filterNot { it.midi == step.midi && (it.string == step.string || step.string == 1) }
        val skipped = if (outcome == Outcome.SKIPPED && step.string == 1) (2..step.strings).map { StringResult(step.midi, it, Outcome.SKIPPED, null, atMs) } else emptyList()
        return copy(results = kept + skipped + StringResult(step.midi, step.string, outcome, cents, atMs, ownBeat, found))
    }

    /** The next string nobody has dealt with: onwards from [after], then whatever was passed over. Null when there is none. */
    fun next(plan: List<PlanStep>, after: PlanStep?): PlanStep? {
        val open = plan.filter { of(it) == null }
        val from = plan.indexOf(after)
        return open.firstOrNull { plan.indexOf(it) > from } ?: open.firstOrNull()
    }

    /** Where to go on after a break. */
    fun resume(plan: List<PlanStep>): PlanStep? = next(plan, results.lastOrNull()?.let { r -> plan.firstOrNull { it.midi == r.midi && it.string == r.string } })

    fun skipped(plan: List<PlanStep>) = plan.filter { of(it)?.outcome == Outcome.SKIPPED }
    /** Keys with every string dealt with and none skipped. */
    fun keysDone(plan: List<PlanStep>): Set<Int> = plan.groupBy { it.midi }.filter { (_, s) -> s.all { of(it).let { r -> r != null && r.outcome != Outcome.SKIPPED } } }.keys
}
