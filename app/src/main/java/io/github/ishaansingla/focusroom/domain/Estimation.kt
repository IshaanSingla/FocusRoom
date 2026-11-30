package io.github.ishaansingla.focusroom.domain

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Time-blindness training: compare how long you *guessed* a task would take with
 * how long it really took, and learn your personal correction factor.
 */

const val MIN_ESTIMATE = 1
const val MAX_ESTIMATE = 600

/** Sessions needed before we trust the pattern enough to suggest a correction. */
const val MIN_SESSIONS_FOR_ADVICE = 3

/** How many recent finished sessions the pattern is based on. */
const val ADVICE_WINDOW = 10

data class EstimateSample(val estimateMin: Int, val actualMin: Int)

data class EstimateStats(
    val sessions: Int,
    /** Median of actual ÷ guess. 1.0 = perfect, 1.5 = tasks take 50% longer than you think. */
    val typicalRatio: Double,
    /** Share of sessions that landed within ±20% of the guess. */
    val closeShare: Double,
)

/** Pattern over the most recent finished sessions (newest first in [samples]). */
fun estimateStats(samples: List<EstimateSample>): EstimateStats? {
    val recent = samples.filter { it.estimateMin > 0 && it.actualMin > 0 }.take(ADVICE_WINDOW)
    if (recent.isEmpty()) return null
    val ratios = recent.map { it.actualMin.toDouble() / it.estimateMin }.sorted()
    val median = if (ratios.size % 2 == 1) {
        ratios[ratios.size / 2]
    } else {
        (ratios[ratios.size / 2 - 1] + ratios[ratios.size / 2]) / 2
    }
    val close = ratios.count { abs(it - 1.0) <= 0.2 }.toDouble() / ratios.size
    return EstimateStats(recent.size, median, close)
}

/** A corrected guess, or null if there isn't enough history or you're already accurate. */
fun suggestedEstimate(guessMin: Int, stats: EstimateStats?): Int? {
    if (stats == null || stats.sessions < MIN_SESSIONS_FOR_ADVICE) return null
    if (abs(stats.typicalRatio - 1.0) < 0.15) return null
    val suggestion = (guessMin * stats.typicalRatio).roundToInt().coerceIn(MIN_ESTIMATE, MAX_ESTIMATE)
    return suggestion.takeIf { it != guessMin }
}

/** One session, in words: "Spot on", "Took 1.6× your guess", "Done in half your guess". */
fun describeRatio(estimateMin: Int, actualMin: Int): String {
    if (estimateMin <= 0) return "No guess"
    val ratio = actualMin.toDouble() / estimateMin
    return when {
        abs(ratio - 1.0) <= 0.1 -> "Spot on"
        ratio > 1.0 -> "Took ${"%.1f".format(ratio)}× your guess"
        else -> "Took ${((1 - ratio) * 100).roundToInt()}% less than your guess"
    }
}

/** The pattern, in words, for the Home and History screens. */
fun describeStats(stats: EstimateStats): String {
    val ratio = stats.typicalRatio
    return when {
        stats.sessions < MIN_SESSIONS_FOR_ADVICE ->
            (MIN_SESSIONS_FOR_ADVICE - stats.sessions).let { left ->
                "Finish $left more task${if (left == 1) "" else "s"} to see your pattern."
            }
        abs(ratio - 1.0) < 0.15 -> "Your guesses are usually close. Nice time sense!"
        ratio > 1.0 -> "Tasks usually take you ${"%.1f".format(ratio)}× your guess. Try padding your next one."
        else -> "You usually finish faster than you guess (${((1 - ratio) * 100).roundToInt()}% sooner)."
    }
}
